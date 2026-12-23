import AVFoundation
import Network

enum Monotonic {
    static var nowMs: Int64 { Int64(ProcessInfo.processInfo.systemUptime * 1000) }
}

/// Microphone level only. Audio buffers are reduced to one number and never stored.
final class SoundMonitor {
    private let queue = DispatchQueue(label: "roomsense.sound")
    private var engine: AVAudioEngine?
    private var observer: NSObjectProtocol?

    /// `publish` is called on an audio or worker thread.
    func start(offsetDb: Double?, publish: @escaping (SensorReading) -> Void) {
        queue.async { [self] in
            tearDown()
            do {
                let audio = AVAudioSession.sharedInstance()
                // Measurement mode asks the system for the least processed microphone signal.
                try audio.setCategory(.record, mode: .measurement)
                try audio.setActive(true)
                let engine = AVAudioEngine()
                let format = engine.inputNode.outputFormat(forBus: 0)
                guard format.sampleRate > 0, format.channelCount > 0 else {
                    throw RoomSenseError("Mikrofon tidak tersedia.")
                }
                let meter = LevelMeter(window: Int(format.sampleRate / 5), offsetDb: offsetDb, publish: publish)
                engine.inputNode.installTap(onBus: 0, bufferSize: 4096, format: format) { buffer, _ in meter.add(buffer) }
                self.engine = engine
                // A headset change stops the engine and can change the sample rate, so start again.
                observer = NotificationCenter.default.addObserver(
                    forName: .AVAudioEngineConfigurationChange, object: engine, queue: nil) { [weak self] _ in
                    self?.start(offsetDb: offsetDb, publish: publish)
                }
                try engine.start()
            } catch {
                tearDown()
                publish(SensorReading(status: .error, detail: "Mikrofon tidak dapat dimulai."))
            }
        }
    }

    func stop() {
        queue.async { [self] in
            guard engine != nil else { return }
            tearDown()
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }

    private func tearDown() {
        if let observer { NotificationCenter.default.removeObserver(observer) }
        observer = nil
        engine?.inputNode.removeTap(onBus: 0)
        engine?.stop()
        engine = nil
    }
}

/// RMS over about 200 ms, smoothed like SoundMonitor.kt. Used by one audio thread only.
private final class LevelMeter {
    private let window: Int
    private let offsetDb: Double?
    private let publish: (SensorReading) -> Void
    private var sumSquares = 0.0
    private var count = 0
    private var smoothed: Double?

    init(window: Int, offsetDb: Double?, publish: @escaping (SensorReading) -> Void) {
        self.window = window
        self.offsetDb = offsetDb
        self.publish = publish
    }

    func add(_ buffer: AVAudioPCMBuffer) {
        guard let samples = buffer.floatChannelData?[0] else { return }
        for i in 0..<Int(buffer.frameLength) {
            let s = Double(samples[i * buffer.stride])
            sumSquares += s * s
        }
        count += Int(buffer.frameLength)
        guard count >= window else { return }
        let dbfs = MeasurementMath.dbfs(sumSquares: sumSquares, count: count)
        let level = smoothed.map { $0 * 0.7 + dbfs * 0.3 } ?? dbfs
        smoothed = level
        sumSquares = 0
        count = 0
        publish(SensorReading(status: .valid, value: level + (offsetDb ?? 0),
                              unit: offsetDb == nil ? "dBFS" : "dB SPL (est.)", source: "microphone_rms",
                              timestampIso: IsoTime.now(), elapsedMs: Monotonic.nowMs, rawDbfs: level,
                              calibrationOffsetDb: offsetDb,
                              detail: offsetDb == nil ? "Belum dikalibrasi" : "Offset referensi; bukan meter tersertifikasi"))
    }
}

/// One timed connection. Every method runs on the queue passed to `start`.
private final class ConnectAttempt: @unchecked Sendable {
    private let connection: NWConnection
    private let source: String
    private var completion: ((SensorReading) -> Void)?
    private var startedNs: UInt64 = 0

    init(_ connection: NWConnection, source: String, completion: @escaping (SensorReading) -> Void) {
        self.connection = connection
        self.source = source
        self.completion = completion
    }

    func start(on queue: DispatchQueue) {
        connection.stateUpdateHandler = { [self] state in
            switch state {
            case .ready:
                let ms = Double(DispatchTime.now().uptimeNanoseconds - startedNs) / 1_000_000
                finish(SensorReading(status: .valid, value: ms, unit: "ms", source: source,
                                     timestampIso: IsoTime.now(), elapsedMs: Monotonic.nowMs))
            case .waiting, .failed:
                finish(SensorReading(status: .error, source: source,
                                     detail: "Koneksi ditolak atau tidak dapat dijangkau. Untuk target lokal, periksa izin Jaringan Lokal."))
            default: break
            }
        }
        queue.asyncAfter(deadline: .now() + 2) { [self] in
            finish(SensorReading(status: .timeout, source: source, detail: "Koneksi TCP melebihi 2 detik"))
        }
        startedNs = DispatchTime.now().uptimeNanoseconds
        connection.start(queue: queue)
    }

    private func finish(_ reading: SensorReading) {
        guard let completion else { return }
        self.completion = nil
        connection.stateUpdateHandler = nil
        connection.cancel()
        completion(reading)
    }
}

/// Time to open one TCP connection to one explicit endpoint, once a second. Not ICMP.
final class LatencyMonitor {
    private let queue = DispatchQueue(label: "roomsense.latency")
    private var task: Task<Void, Never>?

    func start(target: TcpTarget, publish: @escaping (SensorReading) -> Void) {
        stop()
        task = Task.detached { [queue] in
            while !Task.isCancelled {
                publish(await Self.measure(target, on: queue))
                try? await Task.sleep(for: .seconds(1))
            }
        }
    }

    func stop() {
        task?.cancel()
        task = nil
    }

    private static func measure(_ target: TcpTarget, on queue: DispatchQueue) async -> SensorReading {
        let source = "tcp_connect:\(target)"
        // Name lookup is outside the timing, as on Android.
        guard let host = await resolve(target.host), let port = NWEndpoint.Port(rawValue: target.port) else {
            return SensorReading(status: .error, source: source, detail: "Hostname tidak ditemukan")
        }
        return await withCheckedContinuation { continuation in
            let attempt = ConnectAttempt(NWConnection(host: host, port: port, using: .tcp), source: source) {
                continuation.resume(returning: $0)
            }
            queue.async { attempt.start(on: queue) }
        }
    }

    private static func resolve(_ name: String) async -> NWEndpoint.Host? {
        if let ip = IPv4Address(name) { return .ipv4(ip) }
        if let ip = IPv6Address(name) { return .ipv6(ip) }
        return await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .userInitiated).async {
                var hints = addrinfo()
                hints.ai_socktype = SOCK_STREAM
                hints.ai_flags = AI_ADDRCONFIG
                var list: UnsafeMutablePointer<addrinfo>?
                defer { if let list { freeaddrinfo(list) } }
                var text = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                guard getaddrinfo(name, nil, &hints, &list) == 0, let first = list?.pointee,
                      getnameinfo(first.ai_addr, first.ai_addrlen, &text, socklen_t(text.count), nil, 0, NI_NUMERICHOST) == 0
                else { return continuation.resume(returning: nil) }
                continuation.resume(returning: NWEndpoint.Host(String(cString: text)))
            }
        }
    }
}
