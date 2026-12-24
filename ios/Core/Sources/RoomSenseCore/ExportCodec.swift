import Foundation

/// JSON schema v1 and CSV columns, identical to ExportCodec.kt.
enum ExportCodec {
    static func csv(_ session: ScanSession) -> String {
        var out = "session_id,session_name,frame_id,coordinate_system,session_started_at,session_ended_at,sample_id,index,timestamp_iso,measured_at,mode,status,value_numeric,unit,source,raw_dbfs,calibration_offset_db,label,pos_x_m,pos_y_m,pos_z_m\n"
        for s in session.samples.sorted(by: { $0.index < $1.index }) {
            let r = s.reading
            out += [
                cell(session.id), cell(session.name, protectFormula: true), cell(session.frameId),
                cell(session.coordinateSource.jsonLabel), cell(session.startedAt), cell(session.endedAt ?? ""),
                cell(s.id), String(s.index), cell(s.timestampIso), cell(r.timestampIso), cell(s.mode.rawValue),
                cell(r.status.rawValue), number(r.value), cell(r.unit), cell(r.source, protectFormula: true),
                number(r.rawDbfs), number(r.calibrationOffsetDb), cell(r.displayText, protectFormula: true),
                number(Double(s.x)), number(Double(s.y)), number(Double(s.z))
            ].joined(separator: ",") + "\n"
        }
        return out
    }

    /// CSV quoting plus spreadsheet formula protection for user-controlled strings.
    static func cell(_ value: String, protectFormula: Bool = false) -> String {
        let first = value.unicodeScalars.first { !CharacterSet.whitespacesAndNewlines.contains($0) }
        let risky = first.map { "=+-@".unicodeScalars.contains($0) } ?? false
            || value.unicodeScalars.first.map { "\r\n\t".unicodeScalars.contains($0) } ?? false
        let safe = protectFormula && risky ? "'" + value : value
        return "\"" + safe.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }

    private static func number(_ value: Double?) -> String {
        guard let value, value.isFinite else { return "" }
        return String(value)
    }

    static func json(_ session: ScanSession) throws -> Data {
        try encoder(pretty: true).encode(SessionFile(session))
    }

    static func sessionsJson(_ sessions: [ScanSession]) throws -> Data {
        try encoder(pretty: false).encode(BackupFile(schema_version: 1, sessions: sessions.map(SessionFile.init)))
    }

    static func readSessions(_ data: Data) throws -> [ScanSession] {
        let file = try JSONDecoder().decode(BackupFile.self, from: data)
        try require(file.schema_version == 1, "Versi penyimpanan sesi tidak didukung.")
        return try file.sessions.map { try $0.session() }
    }

    private static func encoder(pretty: Bool) -> JSONEncoder {
        let encoder = JSONEncoder()
        encoder.outputFormatting = pretty ? [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
            : [.sortedKeys, .withoutEscapingSlashes]
        return encoder
    }
}

/// Property names are the JSON keys. Optionals are written as explicit nulls, which Android expects.
struct BackupFile: Codable {
    var schema_version: Int
    var sessions: [SessionFile]
}

struct SessionFile: Codable {
    var schema_version: Int
    var session_id: String
    var name: String
    var frame_id: String
    var coordinate_system: String
    var mode: ScanMode
    var started_at: String
    @Nullable var ended_at: String?
    var samples: [SampleFile]

    struct SampleFile: Codable {
        var sample_id: String
        var session_id: String
        var index: Int
        var timestamp: String
        var mode: ScanMode
        var measurement: Measurement
        var position: Position
    }

    struct Measurement: Codable {
        var status: ReadingStatus
        @Nullable var value: Double?
        var unit: String
        var source: String
        var measured_at: String
        @Nullable var raw_dbfs: Double?
        @Nullable var calibration_offset_db: Double?
        @Nullable var detail: String?
        @Nullable var label: String?
    }

    struct Position: Codable {
        var x: Double
        var y: Double
        var z: Double
    }

    init(_ s: ScanSession) {
        func finite(_ v: Double?) -> Double? { v.flatMap { $0.isFinite ? $0 : nil } }
        schema_version = 1
        session_id = s.id
        name = s.name
        frame_id = s.frameId
        coordinate_system = s.coordinateSource.jsonLabel
        mode = s.mode
        started_at = s.startedAt
        ended_at = s.endedAt
        samples = s.samples.sorted { $0.index < $1.index }.map { p in
            SampleFile(sample_id: p.id, session_id: p.sessionId, index: p.index, timestamp: p.timestampIso, mode: p.mode,
                       measurement: Measurement(status: p.reading.status, value: finite(p.reading.value), unit: p.reading.unit,
                                                source: p.reading.source, measured_at: p.reading.timestampIso,
                                                raw_dbfs: finite(p.reading.rawDbfs),
                                                calibration_offset_db: finite(p.reading.calibrationOffsetDb),
                                                detail: p.reading.detail, label: p.reading.displayText),
                       position: Position(x: Double(p.x), y: Double(p.y), z: Double(p.z)))
        }
    }

    func session() throws -> ScanSession {
        try require(schema_version == 1, "Versi JSON RoomSense tidak didukung.")
        try require(coordinate_system == CoordinateSource(frameId: frame_id).jsonLabel,
                    "Sumber koordinat tidak cocok dengan frame sesi.")
        return ScanSession(id: session_id, name: name, frameId: frame_id, mode: mode, startedAt: started_at,
                           endedAt: ended_at, samples: try samples.map { p in
            try require(p.session_id == session_id && p.mode == mode, "Identitas atau mode sampel tidak konsisten.")
            let m = p.measurement
            return RoomSample(id: p.sample_id, sessionId: session_id, index: p.index, timestampIso: p.timestamp, mode: mode,
                              reading: SensorReading(status: m.status, value: m.value, unit: m.unit, source: m.source,
                                                     timestampIso: m.measured_at, rawDbfs: m.raw_dbfs,
                                                     calibrationOffsetDb: m.calibration_offset_db, detail: m.detail ?? ""),
                              x: Float(p.position.x), y: Float(p.position.y), z: Float(p.position.z))
        })
    }
}

/// Codable normally omits nil. This writes `null`, and still accepts a missing key when reading.
@propertyWrapper
struct Nullable<Value: Codable>: Codable {
    var wrappedValue: Value?
    init(wrappedValue: Value?) { self.wrappedValue = wrappedValue }
    init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        wrappedValue = c.decodeNil() ? nil : try c.decode(Value.self)
    }
    func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        if let wrappedValue { try c.encode(wrappedValue) } else { try c.encodeNil() }
    }
}

extension KeyedDecodingContainer {
    func decode<V>(_ type: Nullable<V>.Type, forKey key: Key) throws -> Nullable<V> {
        try decodeIfPresent(type, forKey: key) ?? Nullable(wrappedValue: nil)
    }
}
