import Foundation

struct Vec3: Equatable {
    var x: Float
    var y: Float
    var z: Float

    init(_ x: Float, _ y: Float, _ z: Float) {
        self.x = x
        self.y = y
        self.z = z
    }

    var isFinite: Bool { x.isFinite && y.isFinite && z.isFinite }

    func distanceSquared(_ o: Vec3) -> Float {
        let dx = x - o.x, dy = y - o.y, dz = z - o.z
        return dx * dx + dy * dy + dz * dz
    }

    func lerp(_ o: Vec3, _ t: Float) -> Vec3 {
        Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)
    }
}

struct SpatialValue: Equatable {
    var index: Int
    var position: Vec3
    var value: Double
}

struct HeatCell: Equatable {
    var position: Vec3
    var value: Double
    var support: Int
}

/// Sparse 3D inverse-distance weighting near consecutive measured segments: the same rules and
/// constants as SpatialHeatmap.kt. An estimate of the numeric measurement, not a propagation model.
enum SpatialHeatmap {
    static let maxSamples = 120
    static let maxCells = 480
    static let gridM: Float = 0.20
    static let maxGapM: Float = 1.10
    static let tubeM: Float = 0.22
    static let supportM: Float = 1.10
    private static let minGapM: Float = 0.20
    private static let rawExclusionM: Float = 0.11
    private static let maxNeighbors = 6

    private struct Grid: Hashable {
        var x: Int, y: Int, z: Int
        init(_ x: Int, _ y: Int, _ z: Int) { self.x = x; self.y = y; self.z = z }
        init(_ v: Vec3) {
            func cell(_ a: Float) -> Int { Int((a / gridM + 0.5).rounded(.down)) }
            self.init(cell(v.x), cell(v.y), cell(v.z))
        }
        var position: Vec3 { Vec3(Float(x) * gridM, Float(y) * gridM, Float(z) * gridM) }
    }

    static func build(_ input: [SpatialValue], maxCells limit: Int = maxCells) -> [HeatCell] {
        let limit = min(max(limit, 0), maxCells)
        guard limit > 0 else { return [] }
        var seen = Set<Int>()
        let samples = Array(input
            // Beyond 100 km a pose is corrupt, and would overflow the integer grid.
            .filter { $0.position.isFinite && $0.value.isFinite && seen.insert($0.index).inserted &&
                max(abs($0.position.x), abs($0.position.y), abs($0.position.z)) < 100_000 }
            .sorted { $0.index < $1.index }.suffix(maxSamples))
        guard samples.count >= 2 else { return [] }
        var output: [HeatCell] = []
        var attempted = Set<Grid>()
        // Recent segments first so the bounded field remains useful on a long scan.
        for i in stride(from: samples.count - 1, through: 1, by: -1) {
            let a = samples[i - 1], b = samples[i]
            guard b.index == a.index + 1 else { continue }
            let distance = a.position.distanceSquared(b.position).squareRoot()
            guard distance >= minGapM, distance <= maxGapM else { continue }
            let steps = max(Int((distance / gridM).rounded(.up)), 2)
            for step in 0...steps {
                let center = Grid(a.position.lerp(b.position, Float(step) / Float(steps)))
                for dx in -1...1 { for dy in -1...1 { for dz in -1...1 {
                    let key = Grid(center.x + dx, center.y + dy, center.z + dz)
                    let p = key.position
                    guard !attempted.contains(key), inSegmentTube(p, a.position, b.position) else { continue }
                    attempted.insert(key)
                    guard let cell = estimate(at: p, samples) else { continue }
                    output.append(cell)
                    if output.count >= limit { return output }
                } } }
            }
        }
        return output
    }

    private static func estimate(at p: Vec3, _ samples: [SpatialValue]) -> HeatCell? {
        let near = samples.map { (value: $0.value, d2: $0.position.distanceSquared(p)) }
        // Never replace a measured position with an inferred cell.
        guard !near.contains(where: { $0.d2 < rawExclusionM * rawExclusionM }) else { return nil }
        let used = near.filter { $0.d2 <= supportM * supportM }.sorted { $0.d2 < $1.d2 }.prefix(maxNeighbors)
        guard used.count >= 2 else { return nil }
        var weighted = 0.0, weights = 0.0
        for sample in used {
            let w = 1 / max(Double(sample.d2), 0.01)
            weighted += w * sample.value
            weights += w
        }
        let value = weighted / weights
        return value.isFinite ? HeatCell(position: p, value: value, support: used.count) : nil
    }

    /// The point projects inside the segment, not before or beyond the observations.
    static func inSegmentTube(_ p: Vec3, _ a: Vec3, _ b: Vec3) -> Bool {
        let dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z
        let lengthSq = dx * dx + dy * dy + dz * dz
        guard lengthSq >= minGapM * minGapM, lengthSq <= maxGapM * maxGapM else { return false }
        let t = ((p.x - a.x) * dx + (p.y - a.y) * dy + (p.z - a.z) * dz) / lengthSq
        guard t >= 0.02, t <= 0.98 else { return false }
        return p.distanceSquared(a.lerp(b, t)) <= tubeM * tubeM
    }
}

struct MetricScale {
    let favorable: Double
    let middle: Double
    let unfavorable: Double
    let unit: String

    /// 0 is favourable and 1 unfavourable, for ascending noise/latency and descending signal strength.
    func normalized(_ value: Double) -> Double {
        guard value.isFinite else { return 0 }
        let bad = (value - favorable) / (unfavorable - favorable)
        let pivot = (middle - favorable) / (unfavorable - favorable)
        let t = bad <= pivot ? 0.5 * bad / pivot : 0.5 + 0.5 * (bad - pivot) / (1 - pivot)
        return min(max(t, 0), 1)
    }
}

/// A fixed, continuous visualization palette, not a safety or quality certification.
enum HeatmapPalette {
    static let cool: UInt32 = 0x10B981
    static let mid: UInt32 = 0xF59E0B
    static let hot: UInt32 = 0xEF4444

    static func scale(_ mode: ScanMode, unit: String) -> MetricScale {
        switch mode {
        case .sound:
            return unit == "dBFS" ? MetricScale(favorable: -65, middle: -32.5, unfavorable: -10, unit: "dBFS")
                : MetricScale(favorable: 30, middle: 55, unfavorable: 80, unit: "dB SPL est.")
        case .tcpPublic, .tcpLocal: return MetricScale(favorable: 0, middle: 65, unfavorable: 160, unit: "ms")
        case .wifiRssi: return MetricScale(favorable: -50, middle: -67.5, unfavorable: -90, unit: "dBm")
        }
    }

    static func color(_ mode: ScanMode, unit: String, value: Double) -> UInt32 {
        let t = scale(mode, unit: unit).normalized(value)
        return t <= 0.5 ? blend(cool, mid, t * 2) : blend(mid, hot, (t - 0.5) * 2)
    }

    private static func blend(_ a: UInt32, _ b: UInt32, _ t: Double) -> UInt32 {
        [16, 8, 0].reduce(UInt32(0)) { out, shift in
            let from = Double((a >> UInt32(shift)) & 255), to = Double((b >> UInt32(shift)) & 255)
            return out | UInt32((from + (to - from) * t).rounded()) << UInt32(shift)
        }
    }
}
