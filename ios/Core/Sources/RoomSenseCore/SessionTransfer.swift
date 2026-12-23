import Foundation

struct ImportMerge: Equatable {
    var sessions: [ScanSession]
    var added = 0
    var duplicates = 0
    var conflicts = 0
}

/// Backup and restore of RoomSense v1 JSON from either platform. Imported sessions are never live.
enum SessionTransfer {
    static let maxBytes = 16 * 1024 * 1024
    static let maxSessions = 1000
    static let maxSamples = 30_000

    private struct Probe: Decodable {
        struct Ignored: Decodable { init(from decoder: Decoder) throws {} }
        let schema_version: Double
        let sessions: Ignored?
        let session_id: Ignored?
    }

    static func decode(_ input: Data) throws -> [ScanSession] {
        try require(!input.isEmpty && input.count <= maxBytes, "File kosong atau melebihi batas 16 MiB.")
        guard String(data: input, encoding: .utf8) != nil else { throw RoomSenseError("File bukan JSON UTF-8 yang valid.") }
        let bom = Data([0xEF, 0xBB, 0xBF])
        let data = input.starts(with: bom) ? Data(input.dropFirst(bom.count)) : input
        do {
            let probe = try JSONDecoder().decode(Probe.self, from: data)
            try require(probe.schema_version == 1, "Versi JSON RoomSense tidak didukung.")
            try require((probe.sessions != nil) != (probe.session_id != nil), "Pilih file JSON ekspor atau backup RoomSense.")
            let sessions = probe.sessions != nil ? try ExportCodec.readSessions(data)
                : [try JSONDecoder().decode(SessionFile.self, from: data).session()]
            try validate(sessions)
            return sessions
        } catch is DecodingError {
            throw RoomSenseError("File bukan JSON ekspor atau backup RoomSense yang lengkap.")
        }
    }

    static func encode(_ sessions: [ScanSession]) throws -> Data {
        try validate(sessions)
        let data = try ExportCodec.sessionsJson(sessions)
        try require(data.count <= maxBytes, "Backup melebihi batas 16 MiB. Ekspor sesi secara terpisah.")
        return data
    }

    /// Same ID and contents = duplicate. Same ID with other contents = conflict, never overwritten.
    static func merge(existing: [ScanSession], imported: [ScanSession]) -> ImportMerge {
        var known = Dictionary(existing.map { ($0.id, persisted($0)) }, uniquingKeysWith: { a, _ in a })
        var result = ImportMerge(sessions: existing)
        for session in imported.map(persisted) {
            if let old = known[session.id] {
                if old == session { result.duplicates += 1 } else { result.conflicts += 1 }
            } else {
                known[session.id] = session
                result.sessions.append(session)
                result.added += 1
            }
        }
        if result.added > 0 { result.sessions.sort { $0.startDate > $1.startDate } }
        return result
    }

    private static func persisted(_ session: ScanSession) -> ScanSession {
        var s = session
        s.startedElapsedMs = 0
        s.samples.sort { $0.index < $1.index }
        for i in s.samples.indices { s.samples[i].reading.elapsedMs = 0 }
        return s
    }

    private static func validate(_ sessions: [ScanSession]) throws {
        try require((1...maxSessions).contains(sessions.count), "Backup harus berisi 1–1.000 sesi selesai.")
        try require(sessions.reduce(0) { $0 + $1.samples.count } <= maxSamples,
                    "Backup melebihi 30.000 sampel. Ekspor sesi secara terpisah.")
        try require(Set(sessions.map(\.id)).count == sessions.count, "Backup memiliki ID sesi ganda.")
        try sessions.forEach(validate)
    }

    private static func safeId(_ id: String) -> Bool {
        id.range(of: "^[A-Za-z0-9._:-]{1,128}\\z", options: .regularExpression) != nil
    }

    private static func validate(_ s: ScanSession) throws {
        try require(safeId(s.id) && safeId(s.frameId), "ID sesi atau frame tidak valid.")
        try require(!s.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && s.name.utf16.count <= 256,
                    "Nama sesi tidak valid.")
        try require(IsoTime.parse(s.startedAt) != nil && s.endedAt.flatMap(IsoTime.parse) != nil,
                    "Hanya sesi selesai dengan timestamp valid yang dapat dipulihkan.")
        var ids = Set<String>(), indexes = Set<Int>()
        for p in s.samples {
            let r = p.reading
            try require(p.sessionId == s.id && p.mode == s.mode && safeId(p.id) && ids.insert(p.id).inserted &&
                (1...Int(Int32.max)).contains(p.index) && indexes.insert(p.index).inserted,
                "Identitas atau mode sampel tidak konsisten.")
            try require(Vec3(p.x, p.y, p.z).isFinite, "Koordinat sampel tidak valid.")
            if s.coordinateSource == .manual {
                try require(p.y == 0 && ManualPosition.isValid(x: p.x, z: p.z),
                            "Koordinat manual harus berada pada bidang X/Z, Y=0.")
            }
            try require(r.validValue != nil && s.mode.units.contains(r.unit) && r.rawDbfs?.isFinite != false &&
                r.calibrationOffsetDb?.isFinite != false, "Nilai atau unit sampel tidak valid.")
            try require(IsoTime.parse(p.timestampIso) != nil && IsoTime.parse(r.timestampIso) != nil,
                        "Timestamp sampel tidak valid.")
            try require(r.source.utf16.count <= 512 && r.detail.utf16.count <= 1024, "Metadata sampel terlalu panjang.")
        }
    }
}

/// Private storage in one JSON file, replaced atomically. Never contains recorded audio.
struct SessionStore {
    let file: URL

    func load() throws -> [ScanSession] {
        guard FileManager.default.fileExists(atPath: file.path) else { return [] }
        return try ExportCodec.readSessions(Data(contentsOf: file)).map { s in
            // An interrupted process cannot resume its old AR coordinate frame.
            var s = s
            if s.endedAt == nil { s.endedAt = s.samples.last?.timestampIso ?? s.startedAt }
            return s
        }
    }

    func save(_ sessions: [ScanSession]) throws {
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        try ExportCodec.sessionsJson(sessions).write(to: file, options: .atomic)
    }
}
