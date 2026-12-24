import Foundation

/// Size of the manual map in metres, from the origin corner. A drawing aid, never exported.
struct RoomSize: Equatable {
    var width: Float = 5
    var depth: Float = 4

    init() {}

    init?(width: String, depth: String) {
        func number(_ text: String) -> Float? {
            Float(text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: "."))
        }
        guard let w = number(width), let d = number(depth), (1...100).contains(w), (1...100).contains(d) else { return nil }
        self.width = w
        self.depth = d
    }

    /// The whole room, extended when a point was measured outside it.
    func bounds(with points: [RoomSample]) -> ReviewBounds {
        var b = ReviewBounds(minX: 0, maxX: Double(width), minV: 0, maxV: Double(depth))
        guard !points.isEmpty else { return b }
        let p = SpatialReview.bounds(points, .top)
        b.minX = min(b.minX, p.minX); b.maxX = max(b.maxX, p.maxX)
        b.minV = min(b.minV, p.minV); b.maxV = max(b.maxV, p.maxV)
        return b
    }
}

/// One square of the estimated floor map; x and z are its centre.
struct FloorCell: Equatable {
    var x: Double
    var z: Double
    var value: Double
}

struct FloorField: Equatable {
    var cellMetres = 0.1
    var cells: [FloorCell] = []
}

/// Inverse-distance weighting on the X/Z plane of a manual session, with the same rules as
/// FloorMap.kt. Only squares close to a real point are filled, so unmeasured areas stay empty.
enum FloorMap {
    static let reachM = 1.25
    static let neighborM = 2.5
    static let maxCells = 2500
    static let maxPoints = 500
    private static let minCellM = 0.1
    private static let maxNeighbors = 6

    /// Position under a tap, rounded to 10 cm because a finger is no more precise than that.
    static func position(_ viewport: ReviewViewport, x: Double, y: Double) -> ManualPosition? {
        func snap(_ v: Double) -> Float { Float((v * 10).rounded() / 10) + 0 }
        let world = viewport.unproject(x: x, y: y)
        return ManualPosition(x: snap(world.x), z: snap(world.v))
    }

    /// Bounds of the points with a margin, for a review without a known room size.
    static func reviewBounds(_ points: [RoomSample]) -> ReviewBounds {
        let b = SpatialReview.bounds(points, .top)
        return ReviewBounds(minX: b.minX - 0.5, maxX: b.maxX + 0.5, minV: b.minV - 0.5, maxV: b.maxV + 0.5)
    }

    static func build(_ points: [RoomSample], in bounds: ReviewBounds) -> FloorField {
        let samples = points.compactMap { p in p.reading.validValue.map { (x: Double(p.x), z: Double(p.z), value: $0) } }
            .suffix(maxPoints)
        // One spot says nothing about the area around it.
        guard let first = samples.first, samples.contains(where: { $0.x != first.x || $0.z != first.z }) else { return FloorField() }
        let width = bounds.maxX - bounds.minX, depth = bounds.maxV - bounds.minV
        let size = max(minCellM, (width * depth / Double(maxCells)).squareRoot() * 1.05, max(width, depth) / Double(maxCells))
        let columns = Int((width / size - 1e-9).rounded(.up)), rows = Int((depth / size - 1e-9).rounded(.up))
        var field = FloorField(cellMetres: size)
        for row in 0..<max(rows, 0) {
            for column in 0..<max(columns, 0) {
                let x = bounds.minX + (Double(column) + 0.5) * size
                let z = bounds.minV + (Double(row) + 0.5) * size
                var near: [(d2: Double, value: Double)] = []
                for s in samples {
                    let dx = s.x - x, dz = s.z - z
                    let d2 = dx * dx + dz * dz
                    if d2 <= neighborM * neighborM { near.append((d2, s.value)) }
                }
                near = Array(near.sorted { $0.d2 < $1.d2 }.prefix(maxNeighbors))
                guard near.count >= 2, near[0].d2 <= reachM * reachM else { continue }
                var weighted = 0.0, weights = 0.0
                for sample in near {
                    let w = 1 / max(sample.d2, 0.01)
                    weighted += w * sample.value
                    weights += w
                }
                field.cells.append(FloorCell(x: x, z: z, value: weighted / weights))
            }
        }
        return field
    }
}
