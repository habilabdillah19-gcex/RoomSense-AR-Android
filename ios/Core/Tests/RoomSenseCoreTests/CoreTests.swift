import XCTest
@testable import RoomSenseCore

private let t0 = "2026-12-22T01:00:00Z"

private func session(_ id: String, _ values: [Double], mode: ScanMode = .wifiRssi, unit: String = "dBm",
                     start: String = t0, end: String? = "2026-12-22T09:00:00Z", frame: String = "frame") -> ScanSession {
    ScanSession(id: id, name: id, frameId: frame, mode: mode, startedAt: start, endedAt: end,
                samples: values.enumerated().map { i, v in
        RoomSample(id: "\(id)-p\(i)", sessionId: id, index: i + 1, timestampIso: start, mode: mode,
                   reading: SensorReading(status: .valid, value: v, unit: unit, source: "test", timestampIso: start),
                   x: Float(i) * 0.4, y: 0, z: 0)
    })
}

final class MeasurementTests: XCTestCase {
    func testDbfsAndSamplingDistance() {
        XCTAssertEqual(MeasurementMath.dbfs(sumSquares: 100, count: 100), 0, accuracy: 1e-9)
        XCTAssertEqual(MeasurementMath.dbfs(sumSquares: 1, count: 100), -20, accuracy: 1e-9)
        XCTAssertEqual(MeasurementMath.dbfs(sumSquares: 0, count: 100), -120, accuracy: 1e-9)
        let origin = Vec3(0, 0, 0)
        XCTAssertTrue(MeasurementMath.shouldSample(previous: nil, current: origin))
        XCTAssertFalse(MeasurementMath.shouldSample(previous: origin, current: Vec3(0.39, 0, 0)))
        XCTAssertTrue(MeasurementMath.shouldSample(previous: origin, current: Vec3(0, 0.4, 0)))
        XCTAssertFalse(MeasurementMath.shouldSample(previous: nil, current: Vec3(.nan, 0, 0)))
    }
    func testTcpTargetAcceptsOneHostOnly() throws {
        XCTAssertEqual(try TcpTarget(host: "192.168.1.1", port: 80).description, "192.168.1.1:80")
        XCTAssertEqual(try TcpTarget(host: "2606:4700::1111", port: 443).description, "[2606:4700::1111]:443")
        for host in ["", "http://a.b", "a/b", "a b", "-a", "a;b", "a\n"] { XCTAssertThrowsError(try TcpTarget(host: host, port: 80), host) }
        for port in [0, 65536, -1] { XCTAssertThrowsError(try TcpTarget(host: "a", port: port)) }
    }
    func testIsoTimes() {
        XCTAssertEqual(IsoTime.parse("1970-01-01T00:00:01.5Z")?.timeIntervalSince1970, 1.5)
        XCTAssertNotNil(IsoTime.parse("2026-12-22T01:00:03.123456789Z"))
        for bad in ["", "not-a-time", "2026-02-31T00:00:00Z", "2026-12-22T25:00:00Z", "2026-12-22 01:00:00Z", "2026-12-22T01:00:00"] {
            XCTAssertNil(IsoTime.parse(bad), bad)
        }
        let text = IsoTime.string(Date(timeIntervalSince1970: 1.5))
        XCTAssertEqual(text, "1970-01-01T00:00:01.500Z")
    }
}

final class CaptureTests: XCTestCase {
    private let reading = SensorReading(status: .valid, value: 20, unit: "ms", source: "tcp", timestampIso: t0, elapsedMs: 1500)
    private func live(_ frame: String) -> ScanSession {
        ScanSession(id: "live", name: "live", frameId: frame, mode: .tcpPublic, startedAt: t0, startedElapsedMs: 1000)
    }
    private func manual(_ s: ScanSession, _ r: SensorReading, now: Int64 = 1600) throws -> RoomSample {
        try SampleCapture.manual(session: s, position: ManualPosition(x: 2.5, z: -1)!, reading: r, nowMs: now, capturedAt: t0)
    }
    func testManualPositions() {
        XCTAssertEqual(ManualPosition(x: "1,25", z: " -2 "), ManualPosition(x: 1.25, z: -2))
        for bad in ["", "nan", "inf", "1001", "abc", "1,2,3"] { XCTAssertNil(ManualPosition(x: bad, z: "0"), bad) }
    }
    func testManualCaptureStoresRealReadingOnFloor() throws {
        let p = try manual(live(CoordinateSource.newManualFrameId()), reading)
        XCTAssertEqual([p.x, p.y, p.z], [2.5, 0, -1])
        XCTAssertEqual(p.reading, reading)
        XCTAssertEqual(p.index, 1)
    }
    func testRejectsStaleRepeatedOrForeignReadings() throws {
        var s = live(CoordinateSource.newManualFrameId())
        var r = reading; r.status = .timeout
        XCTAssertThrowsError(try manual(s, r))
        r = reading; r.elapsedMs = 999
        XCTAssertThrowsError(try manual(s, r))
        r = reading; r.unit = "dBm"
        XCTAssertThrowsError(try manual(s, r))
        XCTAssertThrowsError(try manual(s, reading, now: 4100))
        XCTAssertThrowsError(try manual(s, reading, now: 1400))
        XCTAssertThrowsError(try manual(live(CoordinateSource.newArkitFrameId()), reading))
        s.samples = [try manual(s, reading)]
        XCTAssertThrowsError(try manual(s, reading))
        r = reading; r.elapsedMs = 1700
        XCTAssertEqual(try manual(s, r, now: 1800).index, 2)
        s.endedAt = t0
        XCTAssertThrowsError(try manual(s, r, now: 1800))
    }
    func testArCaptureNeedsTheSameFrame() throws {
        let s = live(CoordinateSource.newArkitFrameId())
        func ar(_ frame: String, _ p: Vec3) throws -> RoomSample {
            try SampleCapture.ar(session: s, frameId: frame, position: p, reading: reading, nowMs: 1600, capturedAt: t0)
        }
        XCTAssertEqual(try ar(s.frameId, Vec3(1, 2, 3)).y, 2)
        XCTAssertThrowsError(try ar(CoordinateSource.newArkitFrameId(), Vec3(1, 2, 3)))
        XCTAssertThrowsError(try ar(s.frameId, Vec3(.infinity, 2, 3)))
    }
}

final class HeatmapTests: XCTestCase {
    private func value(_ i: Int, _ x: Float, _ y: Float, _ v: Double) -> SpatialValue { SpatialValue(index: i, position: Vec3(x, y, 0), value: v) }

    func testMidpointAndSupport() throws {
        let cells = SpatialHeatmap.build([value(1, 0, 0, 20), value(2, 0.8, 0, 80)])
        let mid = try XCTUnwrap(cells.first { $0.position.distanceSquared(Vec3(0.4, 0, 0)) < 0.00001 })
        XCTAssertEqual(mid.value, 50, accuracy: 0.0001)
        XCTAssertEqual(mid.support, 2)
        XCTAssertTrue(cells.allSatisfy { (20...80).contains($0.value) })
    }
    func testNoEstimateAcrossGaps() {
        let a = value(1, 0, 0, 10)
        XCTAssertTrue(SpatialHeatmap.build([a]).isEmpty)
        XCTAssertTrue(SpatialHeatmap.build([a, value(2, 1.5, 0, 20)]).isEmpty)
        XCTAssertTrue(SpatialHeatmap.build([a, value(3, 0.6, 0, 20)]).isEmpty)
        XCTAssertTrue(SpatialHeatmap.build([value(1, .nan, 0, 1), value(2, 0.4, 0, 2)]).isEmpty)
        XCTAssertTrue(SpatialHeatmap.build([value(1, 1e30, 0, 1), value(2, 1e30, 0, 2)]).isEmpty)
    }
    func testCaps() {
        let input = (1...200).map { value($0, Float($0) * 0.4, 0, Double($0)) }
        XCTAssertLessThanOrEqual(SpatialHeatmap.build(input).count, SpatialHeatmap.maxCells)
        XCTAssertEqual(SpatialHeatmap.build(input, maxCells: 5).count, 5)
    }
    func testPalette() {
        XCTAssertEqual(HeatmapPalette.color(.wifiRssi, unit: "dBm", value: -50), HeatmapPalette.cool)
        XCTAssertEqual(HeatmapPalette.color(.wifiRssi, unit: "dBm", value: -95), HeatmapPalette.hot)
        XCTAssertEqual(HeatmapPalette.color(.tcpPublic, unit: "ms", value: 65), HeatmapPalette.mid)
        XCTAssertEqual(HeatmapPalette.scale(.sound, unit: "dBFS").normalized(-32.5), 0.5, accuracy: 1e-9)
    }
}

final class ReviewTests: XCTestCase {
    func testViewportKeepsAspectAndFindsPoints() {
        let points = session("a", [-50, -60, -70]).samples
        let bounds = SpatialReview.bounds(points, .top)
        let view = ReviewViewport(bounds: bounds, projection: .top, width: 300, height: 200)
        let a = view.project(x: 0, v: 0), b = view.project(x: 1, v: 1)
        XCTAssertEqual(b.x - a.x, a.y - b.y, accuracy: 1e-9)
        let p = view.project(points[2])
        XCTAssertEqual(view.nearest(points, x: p.x + 3, y: p.y, radius: 24)?.id, points[2].id)
        XCTAssertNil(view.nearest(points, x: p.x, y: p.y + 60, radius: 24))
        let lines = view.gridLines()
        XCTAssertTrue(lines.vertical.contains { abs($0 - a.x) < 1e-6 })
        XCTAssertTrue(lines.vertical.allSatisfy { (0...300).contains($0) })
    }
    func testSubsetKeepsImportantPoints() {
        let points = session("a", (0..<5000).map { -Double($0) }).samples
        let subset = SpatialReview.renderSubset(points, keeping: [points[1234].id, points[4321].id, nil], limit: 100)
        XCTAssertLessThanOrEqual(subset.count, 100)
        XCTAssertGreaterThan(subset.count, 90)
        for i in [0, 1234, 4321, 4999] { XCTAssertTrue(subset.contains { $0.id == points[i].id }) }
        XCTAssertEqual(subset.map(\.index), subset.map(\.index).sorted())
    }
    func testLinksAndExtreme() {
        let s = session("a", [-50, -80, -70])
        XCTAssertTrue(SpatialReview.linked(s.samples[0], s.samples[1]))
        XCTAssertFalse(SpatialReview.linked(s.samples[0], s.samples[2]))
        XCTAssertEqual(SpatialReview.extreme(s.samples, .wifiRssi)?.index, 2)
        XCTAssertEqual(SpatialReview.extreme(s.samples, .sound)?.index, 1)
    }
}

/// The same cases as FloorMapTest.kt.
final class FloorMapTests: XCTestCase {
    private func point(_ i: Int, _ x: Float, _ z: Float, _ v: Double) -> RoomSample {
        RoomSample(id: "p\(i)", sessionId: "s", index: i, timestampIso: t0, mode: .wifiRssi,
                   reading: SensorReading(status: .valid, value: v, unit: "dBm", source: "test", timestampIso: t0), x: x, y: 0, z: z)
    }
    func testRoomSizeIsBoundedAndGrowsWithPoints() throws {
        XCTAssertEqual(RoomSize(width: "3,5", depth: " 4 ")?.width, 3.5)
        for bad in ["", "0", "101", "nan", "abc"] { XCTAssertNil(RoomSize(width: bad, depth: "4"), bad) }
        let room = RoomSize()
        XCTAssertEqual(room.bounds(with: [point(1, 1, 1, -50)]), ReviewBounds(minX: 0, maxX: 5, minV: 0, maxV: 4))
        XCTAssertEqual(room.bounds(with: [point(1, -1, 6, -50)]), ReviewBounds(minX: -1, maxX: 5, minV: 0, maxV: 6))
    }
    func testTapIsRoundedToTenCentimetres() {
        let view = ReviewViewport(bounds: RoomSize().bounds(with: []), projection: .top, width: 500, height: 400, padding: 0)
        XCTAssertEqual(FloorMap.position(view, x: 123, y: 104), ManualPosition(x: 1.2, z: 3))
        XCTAssertEqual(FloorMap.position(view, x: 0, y: 400).map { String($0.x) + String($0.z) }, "0.00.0")
    }
    func testEstimatesOnlyNearRealPoints() throws {
        let bounds = ReviewBounds(minX: 0, maxX: 10, minV: 0, maxV: 4)
        let cells = FloorMap.build([point(1, 1, 1, -40), point(2, 2, 1, -80)], in: bounds).cells
        let mid = try XCTUnwrap(cells.min { hypot($0.x - 1.5, $0.z - 1) < hypot($1.x - 1.5, $1.z - 1) })
        XCTAssertEqual(mid.value, -60, accuracy: 4)
        XCTAssertTrue(cells.allSatisfy { (-80 ... -40).contains($0.value) && $0.x <= 2 + FloorMap.reachM })
        XCTAssertTrue(cells.allSatisfy { (0...10).contains($0.x) && (0...4).contains($0.z) })
    }
    func testNeedsTwoDifferentSpotsAndRespectsLimit() {
        let bounds = RoomSize().bounds(with: [])
        XCTAssertTrue(FloorMap.build([point(1, 1, 1, -40), point(2, 1, 1, -50)], in: bounds).cells.isEmpty)
        XCTAssertTrue(FloorMap.build([point(1, 0, 0, -40), point(2, 4, 4, -50)], in: bounds).cells.isEmpty)
        let grid = (0..<900).map { point($0 + 1, Float($0 % 30), Float($0 / 30), -50) }
        let count = FloorMap.build(grid, in: ReviewBounds(minX: 0, maxX: 29, minV: 0, maxV: 29)).cells.count
        XCTAssertTrue((1000...FloorMap.maxCells).contains(count), "\(count)")
    }
}

final class ComparisonTests: XCTestCase {
    func testStrongerWifiIsBetterInEitherOrder() throws {
        let old = session("old", [-80, -70]), new = session("new", [-60, -50], start: "2026-12-22T01:00:00.500Z")
        for r in [SessionComparison(old, new), SessionComparison(new, old)] {
            let r = try XCTUnwrap(r)
            XCTAssertEqual(r.meanDelta, 20, accuracy: 1e-9)
            XCTAssertEqual([r.worstBefore, r.worstAfter], [-80, -60])
            XCTAssertEqual(r.verdict, .better)
            XCTAssertEqual(r.bandsBefore, BandShare(good: 0, fair: 0.5, poor: 0.5))
            XCTAssertEqual(r.bandsAfter, BandShare(good: 1, fair: 0, poor: 0))
        }
    }
    func testLatencyVerdicts() {
        func ms(_ id: String, _ v: Double, _ start: String) -> ScanSession { session(id, [v], mode: .tcpPublic, unit: "ms", start: start) }
        let a = ms("a", 20, t0)
        XCTAssertEqual(SessionComparison(a, ms("b", 40, "2026-12-22T02:00:00Z"))?.verdict, .worse)
        XCTAssertEqual(SessionComparison(a, ms("b", 24, "2026-12-22T02:00:00Z"))?.verdict, .similar)
    }
    func testOnlyComparableSessions() {
        let a = session("a", [-20], mode: .sound, unit: "dBFS")
        let others = [a, session("b", [60], mode: .sound, unit: "dB SPL (est.)"), session("c", [-60]),
                      session("d", [-20], mode: .sound, unit: "dBFS", end: nil), session("e", [], mode: .sound, unit: "dBFS")]
        for x in others { XCTAssertNil(SessionComparison(a, x)) }
        let ok = session("f", [-30], mode: .sound, unit: "dBFS")
        XCTAssertEqual(SessionComparison.candidates(for: a, in: others + [ok]), [ok])
    }
}

final class TransferTests: XCTestCase {
    private func shared(_ name: String) throws -> Data {
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<5 { url.deleteLastPathComponent() }
        return try Data(contentsOf: url.appendingPathComponent("shared/\(name)"))
    }
    private func object(_ data: Data) throws -> NSDictionary { try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? NSDictionary) }
    private func rejects(_ text: String, _ line: UInt = #line) {
        XCTAssertThrowsError(try SessionTransfer.decode(Data(text.utf8)), line: line) { XCTAssertTrue($0 is RoomSenseError, "\($0)", line: line) }
    }

    /// The same files are read by CrossPlatformFormatTest.kt.
    func testReadsAndroidBackup() throws {
        let sessions = try SessionTransfer.decode(shared("backup-v1-android.json"))
        XCTAssertEqual(sessions.map(\.coordinateSource), [.arcore, .manual])
        XCTAssertEqual(sessions.map(\.mode), [.wifiRssi, .sound])
        XCTAssertEqual(sessions[0].samples[1].x, 0.3)
        XCTAssertEqual(sessions[1].samples[0].reading.calibrationOffsetDb, 93)
        XCTAssertEqual(try object(SessionTransfer.encode(sessions)), try object(shared("backup-v1-android.json")))
    }
    func testIosSampleStaysCurrent() throws {
        let sessions = try SessionTransfer.decode(shared("backup-v1-ios.json"))
        XCTAssertEqual(sessions.map(\.coordinateSource), [.arkit, .manual])
        XCTAssertEqual(try object(SessionTransfer.encode(sessions)), try object(shared("backup-v1-ios.json")))
    }
    func testSingleExportRoundTripAndBom() throws {
        let s = session("s", [-82, -60.5])
        XCTAssertEqual(try SessionTransfer.decode(ExportCodec.json(s)), [s])
        XCTAssertEqual(try SessionTransfer.decode(Data([0xEF, 0xBB, 0xBF]) + SessionTransfer.encode([s])), [s])
    }
    func testMerge() {
        var old = session("s", [-82]); old.startedElapsedMs = 17; old.samples[0].reading.elapsedMs = 33
        var merge = SessionTransfer.merge(existing: [old], imported: [session("s", [-82])])
        XCTAssertEqual(merge, ImportMerge(sessions: [old], duplicates: 1))
        merge = SessionTransfer.merge(existing: [old], imported: [session("s", [-55]), session("new", [-1], start: "2026-12-23T01:00:00Z")])
        XCTAssertEqual([merge.added, merge.duplicates, merge.conflicts], [1, 0, 1])
        XCTAssertEqual(merge.sessions.map(\.id), ["new", "s"])
        XCTAssertEqual(merge.sessions[1], old)
    }
    func testRejectsInvalidFiles() throws {
        let good = String(data: try ExportCodec.json(session("s", [-82])), encoding: .utf8)!
        XCTAssertNoThrow(try SessionTransfer.decode(Data(good.utf8)))
        func broken(_ from: String, _ to: String, _ line: UInt = #line) {
            XCTAssertTrue(good.contains(from), from, line: line)
            rejects(good.replacingOccurrences(of: from, with: to), line)
        }
        broken("\"schema_version\" : 1", "\"schema_version\" : 2")
        broken("ARCore local", "GPS")
        broken("\"index\" : 1", "\"index\" : 1.5")
        broken("\"index\" : 1", "\"index\" : 0")
        broken("\"value\" : -82", "\"value\" : \"-82\"")
        broken("\"value\" : -82", "\"value\" : null")
        broken("\"unit\" : \"dBm\"", "\"unit\" : \"ms\"")
        broken("\"x\" : 0", "\"x\" : 1e100")
        broken("\"ended_at\" : \"2026-12-22T09:00:00Z\"", "\"ended_at\" : null")
        broken("\"started_at\" : \"\(t0)\"", "\"started_at\" : \"kemarin\"")
        broken("\"frame_id\" : \"frame\"", "\"frame_id\" : \"../x\"")
        broken("\"name\" : \"s\"", "\"name\" : \" \"")
        rejects(good + "{}")
        rejects("{}")
        rejects("[]")
        rejects("")
        rejects("{\"nest\":" + String(repeating: "[", count: 5000) + String(repeating: "]", count: 5000) + "}")
        XCTAssertThrowsError(try SessionTransfer.decode(Data([0xC3, 0x28])))
        XCTAssertThrowsError(try SessionTransfer.decode(Data(count: SessionTransfer.maxBytes + 1)))
        XCTAssertThrowsError(try SessionTransfer.encode([session("s", [1]), session("s", [1])]))
        XCTAssertThrowsError(try SessionTransfer.encode([]))
    }
    func testCsvEscaping() {
        XCTAssertEqual(ExportCodec.cell("a\"b"), "\"a\"\"b\"")
        for risky in ["=1+1", " -x", "\t1", "@a"] { XCTAssertEqual(ExportCodec.cell(risky, protectFormula: true), "\"'\(risky)\"") }
        let rows = ExportCodec.csv(session("s", [-82.5])).split(separator: "\n")
        XCTAssertEqual(rows.count, 2)
        XCTAssertTrue(rows[1].contains(",-82.5,\"dBm\","))
    }
    func testStoreClosesInterruptedSessions() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = SessionStore(file: dir.appendingPathComponent("sessions.json"))
        XCTAssertEqual(try store.load(), [])
        try store.save([session("s", [-82], end: nil)])
        XCTAssertEqual(try store.load().first?.endedAt, t0)
        try Data("rusak".utf8).write(to: store.file)
        XCTAssertThrowsError(try store.load())
    }
}
