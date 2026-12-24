import Foundation

/// Descriptive statistics of measured samples only; units are never mixed.
struct SessionSummary: Equatable {
    let unit: String
    let count: Int
    let minimum: Double
    let mean: Double
    let maximum: Double

    static func calculate(_ samples: [RoomSample]) -> [SessionSummary] {
        var order: [String] = []
        var groups: [String: [Double]] = [:]
        for r in samples.map(\.reading) where !r.unit.isEmpty {
            guard let value = r.validValue else { continue }
            if groups[r.unit] == nil { order.append(r.unit) }
            groups[r.unit, default: []].append(value)
        }
        return order.map { unit in
            let v = groups[unit]!
            return SessionSummary(unit: unit, count: v.count, minimum: v.min()!,
                                  mean: v.reduce(0, +) / Double(v.count), maximum: v.max()!)
        }
    }
}

enum QualityBand { case good, fair, poor

    /// The fixed bands of MeasurementMath.color on Android. A visual band, not a safety threshold.
    static func of(_ mode: ScanMode, unit: String, value: Double) -> QualityBand {
        switch mode {
        case .sound:
            return unit == "dBFS" ? (value < -45 ? .good : value < -20 ? .fair : .poor)
                : (value < 45 ? .good : value <= 65 ? .fair : .poor)
        case .tcpPublic, .tcpLocal: return value < 30 ? .good : value <= 100 ? .fair : .poor
        case .wifiRssi: return value >= -60 ? .good : value >= -75 ? .fair : .poor
        }
    }
}

struct BandShare: Equatable {
    var good: Double, fair: Double, poor: Double
}

/// Compares the distribution of two completed sessions, never individual positions: every session
/// has its own local origin. Same rules as SessionComparison.kt.
struct SessionComparison: Equatable {
    enum Verdict { case better, similar, worse }

    let unit: String
    let before: SessionSummary
    let after: SessionSummary
    let worstBefore: Double
    let worstAfter: Double
    let bandsBefore: BandShare
    let bandsAfter: BandShare
    let verdict: Verdict

    /// A difference between two dBm, dBFS or dB SPL values is in dB.
    var deltaUnit: String { unit == "ms" ? "ms" : "dB" }
    var meanDelta: Double { after.mean - before.mean }
    var worstDelta: Double { worstAfter - worstBefore }

    /// Mean changes smaller than this are reported as similar. A display rule, not a statistical test.
    static func similarWithin(_ mode: ScanMode) -> Double {
        mode == .sound || mode == .wifiRssi ? 3 : 5
    }

    /// Completed sessions of the same mode that share a unit with `session`, newest first.
    static func candidates(for session: ScanSession, in all: [ScanSession]) -> [ScanSession] {
        guard session.endedAt != nil else { return [] }
        func units(_ s: ScanSession) -> Set<String> { Set(SpatialReview.eligible(s).map(\.reading.unit)) }
        let mine = units(session)
        return all.filter {
            $0.id != session.id && $0.endedAt != nil && $0.mode == session.mode && !units($0).isDisjoint(with: mine)
        }.sorted { $0.startDate > $1.startDate }
    }

    static func ordered(_ a: ScanSession, _ b: ScanSession) -> (before: ScanSession, after: ScanSession) {
        b.startDate < a.startDate ? (b, a) : (a, b)
    }

    /// The earlier session is always "before", regardless of which one was opened first.
    init?(_ a: ScanSession, _ b: ScanSession) {
        guard a.id != b.id, a.mode == b.mode, a.endedAt != nil, b.endedAt != nil else { return nil }
        let mode = a.mode
        let pair = Self.ordered(a, b)
        let old = SpatialReview.eligible(pair.before), new = SpatialReview.eligible(pair.after)
        guard let unit = old.map(\.reading.unit).first(where: { u in new.contains { $0.reading.unit == u } }),
              let before = SessionSummary.calculate(old).first(where: { $0.unit == unit }),
              let after = SessionSummary.calculate(new).first(where: { $0.unit == unit }) else { return nil }
        func bands(_ samples: [RoomSample]) -> BandShare {
            let all = samples.filter { $0.reading.unit == unit }
                .map { QualityBand.of(mode, unit: unit, value: $0.reading.value ?? 0) }
            func share(_ band: QualityBand) -> Double { Double(all.filter { $0 == band }.count) / Double(all.count) }
            return BandShare(good: share(.good), fair: share(.fair), poor: share(.poor))
        }
        self.unit = unit
        self.before = before
        self.after = after
        worstBefore = mode.lowerIsWorse ? before.minimum : before.maximum
        worstAfter = mode.lowerIsWorse ? after.minimum : after.maximum
        bandsBefore = bands(old)
        bandsAfter = bands(new)
        let gain = (after.mean - before.mean) * (mode.lowerIsWorse ? 1 : -1)
        verdict = abs(gain) < Self.similarWithin(mode) ? .similar : gain > 0 ? .better : .worse
    }
}
