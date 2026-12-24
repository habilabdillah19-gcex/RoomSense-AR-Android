import Foundation

/// Orthographic projections of saved local positions; not a floor plan or a map of the Earth.
enum ReviewProjection: String, CaseIterable, Identifiable {
    case top, side
    var id: String { rawValue }
    var label: String { self == .top ? "Atas (X/Z)" : "Samping (X/Y)" }
    var verticalAxis: String { self == .top ? "Z" : "Y" }
    func vertical(_ s: RoomSample) -> Double { Double(self == .top ? s.z : s.y) }
}

struct ReviewBounds: Equatable {
    var minX = -0.5, maxX = 0.5, minV = -0.5, maxV = 0.5
    var centerX: Double { (minX + maxX) / 2 }
    var centerV: Double { (minV + maxV) / 2 }
}

/// Aspect-preserving viewport: positive X right, positive Z/Y up, metres on both axes.
struct ReviewViewport {
    let bounds: ReviewBounds
    let projection: ReviewProjection
    let width: Double
    let height: Double
    var zoom = 1.0
    var panX = 0.0
    var panY = 0.0
    var padding = 22.0

    var pixelsPerMetre: Double {
        min(max(1, width - 2 * padding) / max(1, bounds.maxX - bounds.minX),
            max(1, height - 2 * padding) / max(1, bounds.maxV - bounds.minV)) * min(max(zoom, 1), 4)
    }

    var gridMetres: Double {
        let desired = 70 / pixelsPerMetre
        let base = pow(10, floor(log10(desired)))
        let mantissa = desired / base
        return base * (mantissa <= 1 ? 1 : mantissa <= 2 ? 2 : mantissa <= 5 ? 5 : 10)
    }

    func project(x: Double, v: Double) -> (x: Double, y: Double) {
        (width / 2 + panX + (x - bounds.centerX) * pixelsPerMetre,
         height / 2 + panY - (v - bounds.centerV) * pixelsPerMetre)
    }

    func unproject(x: Double, y: Double) -> (x: Double, v: Double) {
        ((x - width / 2 - panX) / pixelsPerMetre + bounds.centerX,
         (height / 2 + panY - y) / pixelsPerMetre + bounds.centerV)
    }

    func project(_ s: RoomSample) -> (x: Double, y: Double) {
        project(x: Double(s.x), v: projection.vertical(s))
    }

    /// Pixel positions of the grid lines that cross the canvas.
    func gridLines() -> (vertical: [Double], horizontal: [Double]) {
        func lines(_ length: Double, _ origin: Double) -> [Double] {
            let step = gridMetres * pixelsPerMetre
            var at = origin - (origin / step).rounded(.down) * step
            var out: [Double] = []
            while at <= length && out.count < 64 { out.append(at); at += step }
            return out
        }
        let zero = project(x: 0, v: 0)
        return (lines(width, zero.x), lines(height, zero.y))
    }

    func nearest(_ points: [RoomSample], x: Double, y: Double, radius: Double) -> RoomSample? {
        var best: RoomSample?
        var distanceSq = radius * radius
        for point in points {
            let p = project(point)
            let d = (x - p.x) * (x - p.x) + (y - p.y) * (y - p.y)
            if d <= distanceSq { distanceSq = d; best = point }
        }
        return best
    }
}

/// Pure replay calculations; no sensor reads, interpolation or changes to session data.
enum SpatialReview {
    static let maxRenderPoints = 1500

    static func eligible(_ session: ScanSession) -> [RoomSample] {
        session.samples.filter {
            $0.sessionId == session.id && $0.mode == session.mode && $0.index > 0 &&
                $0.reading.validValue != nil && !$0.reading.unit.isEmpty && Vec3($0.x, $0.y, $0.z).isFinite
        }.sorted { $0.index < $1.index }
    }

    static func bounds(_ points: [RoomSample], _ projection: ReviewProjection) -> ReviewBounds {
        guard let first = points.first else { return ReviewBounds() }
        let v0 = projection.vertical(first)
        var b = ReviewBounds(minX: Double(first.x), maxX: Double(first.x), minV: v0, maxV: v0)
        for p in points {
            let x = Double(p.x), v = projection.vertical(p)
            b.minX = min(b.minX, x); b.maxX = max(b.maxX, x)
            b.minV = min(b.minV, v); b.maxV = max(b.maxV, v)
        }
        return b
    }

    static func extreme(_ points: [RoomSample], _ mode: ScanMode) -> RoomSample? {
        func value(_ s: RoomSample) -> Double { s.reading.value ?? 0 }
        // First of equal values, as on Android.
        return points.reduce(nil as RoomSample?) { best, p in
            guard let best else { return p }
            return (mode.lowerIsWorse ? value(p) < value(best) : value(p) > value(best)) ? p : best
        }
    }

    /// A bounded, evenly spaced subset; first, last, extreme and selected always remain visible.
    static func renderSubset(_ points: [RoomSample], keeping ids: [String?], limit: Int = maxRenderPoints) -> [RoomSample] {
        guard points.count > limit, limit >= 4 else { return points }
        let wanted = Set(ids.compactMap { $0 })
        var picked: Set<Int> = [0, points.count - 1]
        for (i, p) in points.enumerated() where wanted.contains(p.id) { picked.insert(i) }
        let step = Double(points.count) / Double(limit - picked.count)
        for n in 0..<(limit - picked.count) { picked.insert(Int(Double(n) * step)) }
        return picked.sorted().map { points[$0] }
    }

    /// Only short links between consecutive observations in the same unit and frame.
    static func linked(_ a: RoomSample, _ b: RoomSample) -> Bool {
        guard b.index == a.index + 1, a.sessionId == b.sessionId, a.mode == b.mode,
              a.reading.unit == b.reading.unit else { return false }
        return Vec3(a.x, a.y, a.z).distanceSquared(Vec3(b.x, b.y, b.z)) <= 1.1 * 1.1
    }
}
