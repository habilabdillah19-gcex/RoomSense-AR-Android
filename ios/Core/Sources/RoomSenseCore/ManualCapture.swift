import Foundation

/// Floor position in a user-defined origin; not an AR, GPS or odometry measurement.
struct ManualPosition: Equatable {
    let x: Float
    let z: Float

    init?(x: Float, z: Float) {
        guard Self.isValid(x: x, z: z) else { return nil }
        self.x = x
        self.z = z
    }

    init?(x: String, z: String) {
        func number(_ text: String) -> Float? {
            Float(text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: "."))
        }
        guard let x = number(x), let z = number(z) else { return nil }
        self.init(x: x, z: z)
    }

    static func isValid(x: Float, z: Float) -> Bool {
        x.isFinite && z.isFinite && abs(x) <= 1000 && abs(z) <= 1000
    }
}

/// The only place where a live reading becomes a stored sample, for both AR and manual scans.
enum SampleCapture {
    static func manual(session: ScanSession, position: ManualPosition, reading: SensorReading,
                       nowMs: Int64, capturedAt: String) throws -> RoomSample {
        try require(session.coordinateSource == .manual, "Mulai sesi manual yang aktif terlebih dahulu.")
        return try capture(session: session, position: Vec3(position.x, 0, position.z), reading: reading,
                           nowMs: nowMs, capturedAt: capturedAt)
    }

    static func ar(session: ScanSession, frameId: String, position: Vec3, reading: SensorReading,
                   nowMs: Int64, capturedAt: String) throws -> RoomSample {
        try require(session.coordinateSource == .arkit && session.frameId == frameId,
                    "Frame AR sudah berganti. Mulai sesi baru.")
        try require(position.isFinite, "Posisi AR tidak valid.")
        return try capture(session: session, position: position, reading: reading,
                           nowMs: nowMs, capturedAt: capturedAt)
    }

    static func canCapture(session: ScanSession, reading: SensorReading, nowMs: Int64) -> Bool {
        (try? check(session: session, reading: reading, nowMs: nowMs)) != nil
    }

    private static func check(session: ScanSession, reading: SensorReading, nowMs: Int64) throws {
        try require(session.endedAt == nil, "Sesi sudah berakhir.")
        try require(reading.isFresh(nowMs: nowMs, maxAgeMs: session.mode.maxReadingAgeMs) &&
            reading.elapsedMs >= session.startedElapsedMs, "Tunggu pembacaan sensor terbaru di titik ini.")
        try require(session.mode.units.contains(reading.unit), "Unit pembacaan tidak sesuai dengan sesi.")
        try require(reading.elapsedMs > (session.samples.last?.reading.elapsedMs ?? -1),
                    "Tunggu pembacaan baru sebelum menyimpan titik berikutnya.")
    }

    private static func capture(session: ScanSession, position: Vec3, reading: SensorReading,
                                nowMs: Int64, capturedAt: String) throws -> RoomSample {
        try check(session: session, reading: reading, nowMs: nowMs)
        return RoomSample(sessionId: session.id, index: session.samples.count + 1, timestampIso: capturedAt,
                          mode: session.mode, reading: reading, x: position.x, y: position.y, z: position.z)
    }
}
