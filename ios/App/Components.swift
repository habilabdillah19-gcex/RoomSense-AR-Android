import SwiftUI

extension Color {
    init(rgb: UInt32) {
        self.init(red: Double((rgb >> 16) & 255) / 255, green: Double((rgb >> 8) & 255) / 255, blue: Double(rgb & 255) / 255)
    }
    static let brand = Color("AccentColor")
    static func metric(_ s: RoomSample) -> Color {
        Color(rgb: HeatmapPalette.color(s.mode, unit: s.reading.unit, value: s.reading.value ?? 0))
    }
}

func fixed(_ value: Double, _ digits: Int = 1) -> String { String(format: "%.\(digits)f", value) }

func short(_ value: Double) -> String { value == value.rounded() ? fixed(value, 0) : fixed(value) }

func localDate(_ iso: String) -> String {
    IsoTime.parse(iso)?.formatted(date: .abbreviated, time: .shortened) ?? iso
}

private struct OverCameraKey: EnvironmentKey { static let defaultValue = false }

extension EnvironmentValues {
    /// Panels are translucent over the camera and solid elsewhere, where a material has no contrast.
    var overCamera: Bool {
        get { self[OverCameraKey.self] }
        set { self[OverCameraKey.self] = newValue }
    }
}

struct Panel<Content: View>: View {
    @Environment(\.overCamera) private var overCamera
    private let content: Content
    init(@ViewBuilder content: () -> Content) { self.content = content() }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(14)
            .background(overCamera ? AnyShapeStyle(.regularMaterial) : AnyShapeStyle(Color(.secondarySystemGroupedBackground)), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
    }
}

struct MetricLegend: View {
    let mode: ScanMode
    let unit: String

    var body: some View {
        let scale = HeatmapPalette.scale(mode, unit: unit)
        VStack(spacing: 3) {
            LinearGradient(colors: [HeatmapPalette.cool, HeatmapPalette.mid, HeatmapPalette.hot].map(Color.init(rgb:)),
                           startPoint: .leading, endPoint: .trailing)
                .frame(height: 8).clipShape(Capsule())
            HStack {
                Text("\(short(scale.favorable)) \(scale.unit)")
                Spacer()
                Text(short(scale.middle))
                Spacer()
                Text("\(short(scale.unfavorable)) \(scale.unit)")
            }
            .font(.caption2).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Skala warna dari \(short(scale.favorable)) sampai \(short(scale.unfavorable)) \(scale.unit)")
    }
}

/// Measured points on a metric grid, shared by the manual panel and the spatial review.
struct PointMap: View {
    let points: [RoomSample]
    let projection: ReviewProjection
    var selectedId: String?
    var extremeId: String?
    var showLinks = false
    var zoom = 1.0
    var pan = CGSize.zero
    var onSelect: ((RoomSample) -> Void)?

    var body: some View {
        let bounds = SpatialReview.bounds(points, projection)
        let shown = SpatialReview.renderSubset(points, keeping: [selectedId, extremeId])
        GeometryReader { geo in
            let viewport = ReviewViewport(bounds: bounds, projection: projection, width: geo.size.width, height: geo.size.height,
                                          zoom: zoom, panX: pan.width, panY: pan.height)
            Canvas { context, size in draw(context, size, viewport, shown) }
                .contentShape(Rectangle())
                .onTapGesture { at in
                    if let hit = viewport.nearest(shown, x: at.x, y: at.y, radius: 24) { onSelect?(hit) }
                }
            Text("+\(projection.verticalAxis) ↑   +X →   grid \(gridLabel(viewport.gridMetres)) m")
                .font(.caption2).padding(6)
                .background(.thinMaterial, in: RoundedRectangle(cornerRadius: 8))
                .padding(8)
        }
        .background(Color(.tertiarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Peta \(projection.label), \(points.count) titik terukur")
    }

    private func gridLabel(_ metres: Double) -> String { metres >= 1 ? fixed(metres, 0) : String(metres) }

    private func draw(_ context: GraphicsContext, _ size: CGSize, _ viewport: ReviewViewport, _ shown: [RoomSample]) {
        func at(_ s: RoomSample) -> CGPoint { let p = viewport.project(s); return CGPoint(x: p.x, y: p.y) }
        func circle(_ c: CGPoint, _ r: Double) -> Path { Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: 2 * r, height: 2 * r)) }
        let lines = viewport.gridLines()
        var grid = Path()
        for x in lines.vertical { grid.move(to: CGPoint(x: x, y: 0)); grid.addLine(to: CGPoint(x: x, y: size.height)) }
        for y in lines.horizontal { grid.move(to: CGPoint(x: 0, y: y)); grid.addLine(to: CGPoint(x: size.width, y: y)) }
        context.stroke(grid, with: .color(Color(.separator)), lineWidth: 0.5)
        if showLinks {
            var path = Path()
            for (a, b) in zip(shown, shown.dropFirst()) where SpatialReview.linked(a, b) { path.move(to: at(a)); path.addLine(to: at(b)) }
            context.stroke(path, with: .color(.secondary.opacity(0.5)), lineWidth: 2)
        }
        for s in shown { context.fill(circle(at(s), 5), with: .color(.metric(s))) }
        if let s = shown.first(where: { $0.id == extremeId }) { context.stroke(circle(at(s), 7), with: .color(.primary), lineWidth: 1.5) }
        if let s = shown.first(where: { $0.id == selectedId }) {
            context.fill(circle(at(s), 7), with: .color(.metric(s)))
            context.stroke(circle(at(s), 10), with: .color(.primary), lineWidth: 2)
        }
    }
}

struct SummaryRow: View {
    let summary: SessionSummary
    var body: some View {
        HStack {
            item("Min", summary.minimum)
            Spacer()
            item("Rata-rata", summary.mean)
            Spacer()
            item("Maks", summary.maximum)
        }
    }
    private func item(_ title: String, _ value: Double) -> some View {
        VStack(alignment: .leading) {
            Text(title).font(.caption).foregroundStyle(.secondary)
            Text("\(fixed(value)) \(summary.unit)").fontWeight(.semibold).monospacedDigit()
        }
        .accessibilityElement(children: .combine)
    }
}
