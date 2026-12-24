import Foundation

struct RoomSenseError: LocalizedError, Equatable {
    let message: String
    init(_ message: String) { self.message = message }
    var errorDescription: String? { message }
}

func require(_ condition: Bool, _ message: @autoclosure () -> String) throws {
    if !condition { throw RoomSenseError(message()) }
}

/// Raw values are part of the JSON format shared with Android.
enum ScanMode: String, Codable, CaseIterable, Identifiable {
    case sound = "SOUND"
    case tcpPublic = "TCP_PUBLIC"
    case tcpLocal = "TCP_LOCAL"
    case wifiRssi = "WIFI_RSSI"

    var id: String { rawValue }

    var label: String {
        switch self {
        case .sound: return "Suara"
        case .tcpPublic: return "Latensi internet (TCP)"
        case .tcpLocal: return "Latensi target lokal (TCP)"
        case .wifiRssi: return "Kekuatan sinyal Wi-Fi"
        }
    }

    var shortLabel: String {
        switch self {
        case .sound: return "Suara"
        case .tcpPublic: return "Internet"
        case .tcpLocal: return "Lokal"
        case .wifiRssi: return "Wi-Fi"
        }
    }

    /// iOS gives ordinary apps no Wi-Fi RSSI, so that mode only appears in sessions imported from Android.
    static let recordable: [ScanMode] = [.sound, .tcpPublic, .tcpLocal]

    var units: Set<String> {
        switch self {
        case .sound: return ["dBFS", "dB SPL (est.)", "dB SPL"]
        case .wifiRssi: return ["dBm"]
        case .tcpPublic, .tcpLocal: return ["ms"]
        }
    }

    /// Oldest reading, in milliseconds, that may still be stored as a sample.
    var maxReadingAgeMs: Int64 { self == .sound ? 1200 : 2500 }

    /// Signal strength gets worse downwards; noise and latency get worse upwards.
    var lowerIsWorse: Bool { self == .wifiRssi }
}

enum ReadingStatus: String, Codable {
    case waiting = "WAITING", valid = "VALID", timeout = "TIMEOUT"
    case unavailable = "UNAVAILABLE", error = "ERROR"
}

struct SensorReading: Equatable {
    var status: ReadingStatus = .waiting
    var value: Double?
    var unit = ""
    var source = ""
    var timestampIso = ""
    /// Monotonic clock of the running process; never exported.
    var elapsedMs: Int64 = 0
    var rawDbfs: Double?
    var calibrationOffsetDb: Double?
    var detail = ""

    var validValue: Double? {
        guard status == .valid, let value, value.isFinite else { return nil }
        return value
    }

    func isFresh(nowMs: Int64, maxAgeMs: Int64 = 2500) -> Bool {
        validValue != nil && (0...maxAgeMs).contains(nowMs - elapsedMs)
    }

    var displayText: String {
        switch status {
        case .valid: return value.map { String(format: "%.1f ", $0) + unit } ?? "—"
        case .waiting: return "Menunggu"
        case .timeout: return "Timeout"
        case .unavailable: return "Tidak tersedia"
        case .error: return "Gagal"
        }
    }
}

/// One explicit host, not a URL, range, path or shell command.
struct TcpTarget: Equatable, CustomStringConvertible {
    let host: String
    let port: UInt16

    init(host: String, port: Int) throws {
        try require((1...253).contains(host.count) &&
            host.range(of: "^[A-Za-z0-9][A-Za-z0-9.:-]*\\z", options: .regularExpression) != nil,
            "Masukkan hostname atau alamat IP yang valid.")
        try require((1...65535).contains(port), "Port harus 1–65535.")
        self.host = host
        self.port = UInt16(port)
    }

    var description: String { host.contains(":") ? "[\(host)]:\(port)" : "\(host):\(port)" }
}

struct RoomSample: Equatable, Identifiable {
    var id = UUID().uuidString.lowercased()
    var sessionId: String
    var index: Int
    var timestampIso: String
    var mode: ScanMode
    var reading: SensorReading
    var x: Float
    var y: Float
    var z: Float
}

struct ScanSession: Equatable, Identifiable {
    var id = UUID().uuidString.lowercased()
    var name: String
    var frameId: String
    var mode: ScanMode
    var startedAt = IsoTime.now()
    /// Monotonic start is relevant only to the live process, not imported history.
    var startedElapsedMs: Int64 = 0
    var endedAt: String?
    var samples: [RoomSample] = []

    var coordinateSource: CoordinateSource { CoordinateSource(frameId: frameId) }
    var startDate: Date { IsoTime.parse(startedAt) ?? .distantPast }
}

/// Keeps poses measured by either AR platform distinct from coordinates typed by the user.
enum CoordinateSource: Equatable {
    case arcore, arkit, manual

    private static let manualPrefix = "manual:"
    private static let arkitPrefix = "arkit:"

    init(frameId: String) {
        if frameId.hasPrefix(Self.manualPrefix) { self = .manual }
        else if frameId.hasPrefix(Self.arkitPrefix) { self = .arkit }
        else { self = .arcore }
    }

    /// Part of the JSON and CSV format shared with Android.
    var jsonLabel: String {
        switch self {
        case .arcore: return "ARCore local Cartesian; metres; Y-up; not GPS"
        case .arkit: return "ARKit local Cartesian; metres; Y-up; not GPS"
        case .manual: return "Manual local floor X/Z; metres; Y=0 placeholder; not GPS"
        }
    }

    var title: String {
        switch self {
        case .arcore: return "ARCore (Android) · posisi otomatis"
        case .arkit: return "ARKit · posisi otomatis"
        case .manual: return "Manual 2D · posisi input pengguna"
        }
    }

    static func newManualFrameId() -> String { manualPrefix + UUID().uuidString.lowercased() }
    static func newArkitFrameId() -> String { arkitPrefix + UUID().uuidString.lowercased() }
}

enum IsoTime {
    static func now() -> String { string(Date()) }

    static func string(_ date: Date) -> String {
        date.formatted(.iso8601.year().month().day().timeZone(separator: .omitted)
            .time(includingFractionalSeconds: true).timeSeparator(.colon).dateSeparator(.dash))
    }

    /// UTC instants as written by java.time.Instant: zero to nine fractional digits and a trailing Z.
    static func parse(_ text: String) -> Date? {
        guard text.utf8.count <= 64,
              text.range(of: "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}([.][0-9]{1,9})?Z\\z",
                         options: .regularExpression) != nil else { return nil }
        let part = text.dropLast().split(separator: ".")
        let n = part[0].split(whereSeparator: { "-T:".contains($0) }).compactMap { Int($0) }
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        let wanted = DateComponents(year: n[0], month: n[1], day: n[2], hour: n[3], minute: n[4], second: n[5])
        guard let date = calendar.date(from: wanted),
              // Calendar silently rolls 31 February over; a stored timestamp must be a real one.
              calendar.dateComponents([.year, .month, .day, .hour, .minute, .second], from: date) == wanted
        else { return nil }
        let fraction = part.count > 1 ? Double("0." + part[1]) ?? 0 : 0
        return date.addingTimeInterval(fraction)
    }
}

enum MeasurementMath {
    static func dbfs(sumSquares: Double, count: Int) -> Double {
        20 * log10(max((sumSquares / Double(max(count, 1))).squareRoot(), 1e-6))
    }

    static func shouldSample(previous: Vec3?, current: Vec3, distance: Float = 0.4) -> Bool {
        guard current.isFinite else { return false }
        guard let previous else { return true }
        return previous.distanceSquared(current) >= distance * distance
    }
}
