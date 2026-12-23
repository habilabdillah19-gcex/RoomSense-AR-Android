import AVFoundation
import SwiftUI

@MainActor
final class AppModel: ObservableObject {
    struct Transfer: Equatable {
        var busy = false
        var message: String?
        var isError = false
    }

    @Published private(set) var sessions: [ScanSession] = []
    @Published private(set) var activeId: String?
    @Published private(set) var ready = false
    @Published private(set) var storageError: String?
    @Published private(set) var reading = SensorReading()
    @Published private(set) var arStatus = ARStatus()
    @Published private(set) var heatStats = HeatmapStats()
    @Published private(set) var transfer = Transfer()
    @Published var notice: String?

    let ar = ARScanController()
    private let sound = SoundMonitor()
    private let latency = LatencyMonitor()
    private let store: SessionStore
    private var sensorToken = UUID()
    private var saveTask: Task<Void, Never>?
    private var unsaved = false
    private var interruption: NSObjectProtocol?

    var active: ScanSession? { sessions.first { $0.id == activeId } }
    var scanning: Bool { activeId != nil }
    var canStart: Bool { ready && storageError == nil && !transfer.busy && !scanning }

    init(store: SessionStore = SessionStore(file: URL.applicationSupportDirectory
        .appending(path: "RoomSense/roomsense_sessions_v1.json"))) {
        self.store = store
        // ARKit and its delegate run on the main thread; see ARScanController.
        ar.onPose = { [weak self] p, frame in MainActor.assumeIsolated { self?.recordAR(p, frameId: frame) } }
        ar.onStatus = { [weak self] s in MainActor.assumeIsolated { self?.arStatus = s } }
        ar.onStats = { [weak self] s in MainActor.assumeIsolated { self?.setStats(s) } }
        ar.onFrameLost = { [weak self] in
            MainActor.assumeIsolated { if self?.active?.coordinateSource == .arkit { self?.stopScan() } }
        }
        interruption = NotificationCenter.default.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] note in
            let began = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue
            MainActor.assumeIsolated {
                guard let self, began, self.active?.mode == .sound else { return }
                self.stopScan()
                self.notice = "Mikrofon dipakai aplikasi lain. Scan diakhiri."
            }
        }
        Task { await load() }
    }

    private func setStats(_ stats: HeatmapStats) { if stats != heatStats { heatStats = stats } }

    private func load() async {
        let store = store
        do {
            sessions = try await Task.detached { try store.load() }.value
            ready = true
        } catch {
            storageError = "Riwayat gagal dibaca. Scan baru dinonaktifkan agar data tidak tertimpa."
        }
    }

    // MARK: Scanning

    func startScan(mode: ScanMode, name: String, offsetDb: Double?, target: TcpTarget?, manual: Bool) async {
        notice = nil
        guard canStart else { return }
        if mode == .sound, !(await AVAudioApplication.requestRecordPermission()) {
            notice = "Izin mikrofon diperlukan untuk mode suara. Aktifkan di Pengaturan."
            return
        }
        // The permission prompt can take a while, so check the state again after it.
        guard canStart else { return }
        let frameId: String
        if manual {
            frameId = CoordinateSource.newManualFrameId()
        } else {
            guard arStatus.tracking, let current = ar.frameId else {
                notice = "Tunggu tracking AR aktif. Gerakkan kamera perlahan."
                return
            }
            frameId = current
            ar.clear()
        }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let session = ScanSession(name: trimmed.isEmpty ? "Scan \(sessions.count + 1)" : trimmed,
                                  frameId: frameId, mode: mode, startedElapsedMs: Monotonic.nowMs)
        let token = UUID()
        let publish: (SensorReading) -> Void = { [weak self] reading in
            Task { @MainActor in if self?.sensorToken == token { self?.reading = reading } }
        }
        sensorToken = token
        reading = SensorReading()
        if mode == .sound {
            sound.start(offsetDb: offsetDb, publish: publish)
        } else if let target {
            latency.start(target: target, publish: publish)
        } else {
            notice = "Target TCP belum valid."
            return
        }
        sessions.insert(session, at: 0)
        activeId = session.id
        UIApplication.shared.isIdleTimerDisabled = true
        save()
    }

    func stopScan() {
        sensorToken = UUID()
        sound.stop()
        latency.stop()
        reading = SensorReading()
        UIApplication.shared.isIdleTimerDisabled = false
        guard let i = sessions.firstIndex(where: { $0.id == activeId }) else { return }
        activeId = nil
        sessions[i].endedAt = IsoTime.now()
        save()
    }

    func recordManual(_ position: ManualPosition) {
        guard let session = active else { return }
        do {
            append(try SampleCapture.manual(session: session, position: position, reading: reading,
                                            nowMs: Monotonic.nowMs, capturedAt: IsoTime.now()))
            notice = nil
        } catch {
            notice = error.localizedDescription
        }
    }

    private func recordAR(_ position: Vec3, frameId: String) -> RoomSample? {
        guard let session = active, session.coordinateSource == .arkit else { return nil }
        let last = session.samples.last.map { Vec3($0.x, $0.y, $0.z) }
        guard MeasurementMath.shouldSample(previous: last, current: position),
              let sample = try? SampleCapture.ar(session: session, frameId: frameId, position: position, reading: reading,
                                                 nowMs: Monotonic.nowMs, capturedAt: IsoTime.now()) else { return nil }
        append(sample)
        return sample
    }

    private func append(_ sample: RoomSample) {
        guard let i = sessions.firstIndex(where: { $0.id == sample.sessionId }) else { return }
        sessions[i].samples.append(sample)
        save()
    }

    func delete(_ id: String) {
        guard ready, id != activeId, !transfer.busy else { return }
        sessions.removeAll { $0.id == id }
        save()
    }

    // MARK: Storage

    /// Writes the newest state; changes made during a write are combined into the next one.
    func save() {
        guard ready else { return }
        unsaved = true
        guard saveTask == nil else { return }
        let background = UIApplication.shared.beginBackgroundTask()
        saveTask = Task {
            while unsaved {
                unsaved = false
                do {
                    try await write(sessions)
                    storageError = nil
                } catch {
                    storageError = "Gagal menyimpan sesi. Segera ekspor data dan coba simpan lagi."
                }
            }
            saveTask = nil
            UIApplication.shared.endBackgroundTask(background)
        }
    }

    private func write(_ snapshot: [ScanSession]) async throws {
        let store = store
        try await Task.detached { try store.save(snapshot) }.value
    }

    // MARK: Backup

    func clearTransferMessage() { if !transfer.busy { transfer = Transfer() } }

    func makeBackup() async -> JSONDocument? {
        guard ready, !scanning, !transfer.busy else { return nil }
        transfer = Transfer(busy: true, message: "Menyiapkan backup…")
        let snapshot = sessions
        do {
            let data = try await Task.detached { try SessionTransfer.encode(snapshot) }.value
            transfer = Transfer()
            return JSONDocument(data: data)
        } catch {
            transfer = Transfer(message: error.localizedDescription, isError: true)
            return nil
        }
    }

    func finishBackup(_ result: Result<URL, Error>) {
        switch result {
        case .success: transfer = Transfer(message: "Backup tersimpan. Pastikan file berada di luar aplikasi RoomSense.")
        case .failure: transfer = Transfer(message: "Backup gagal ditulis.", isError: true)
        }
    }

    func importFile(_ result: Result<URL, Error>) async {
        guard case .success(let url) = result else {
            transfer = Transfer(message: "File tidak dapat dibuka.", isError: true)
            return
        }
        guard canStart else {
            transfer = Transfer(message: "Akhiri scan dan pastikan riwayat siap sebelum impor.", isError: true)
            return
        }
        transfer = Transfer(busy: true, message: "Memvalidasi dan memulihkan sesi…")
        do {
            let existing = sessions
            let merge = try await Task.detached {
                SessionTransfer.merge(existing: existing, imported: try SessionTransfer.decode(Self.read(url)))
            }.value
            if merge.added > 0 {
                // Publish restored sessions only after they are safely on disk.
                await saveTask?.value
                try await write(merge.sessions)
                sessions = merge.sessions
            }
            transfer = Transfer(message: "\(merge.added) sesi dipulihkan · \(merge.duplicates) duplikat dilewati · \(merge.conflicts) konflik dilewati. Sesi lama tetap tersimpan.",
                                isError: merge.conflicts > 0)
        } catch let error as RoomSenseError {
            transfer = Transfer(message: error.message, isError: true)
        } catch {
            transfer = Transfer(message: "Impor gagal. Sesi lama tidak diganti.", isError: true)
        }
    }

    nonisolated private static func read(_ url: URL) throws -> Data {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        try require(size <= SessionTransfer.maxBytes, "File melebihi batas 16 MiB.")
        return try Data(contentsOf: url)
    }
}
