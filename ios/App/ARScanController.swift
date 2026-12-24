import ARKit
import SceneKit
import SwiftUI

struct ARStatus: Equatable {
    var message = "Menyiapkan kamera AR…"
    var tracking = false
    var guidance: String?
    var canRetry = false
    var cameraDenied = false
}

struct VisualizationOptions: Equatable {
    var heatmap = true
    var opacity = 0.65
    var radiusM = 0.075
    var showMeasured = true
}

struct HeatmapStats: Equatable {
    var measured = 0
    var estimated = 0
}

/// Owns the ARKit session and draws measured points and the estimated field. All calls and
/// callbacks are on the main thread; only the IDW field is computed elsewhere.
@MainActor
final class ARScanController: NSObject, @preconcurrency ARSessionDelegate {
    static let isSupported = ARWorldTrackingConfiguration.isSupported

    /// Called for every tracked frame; returns the sample when the model stored one.
    var onPose: (@MainActor (Vec3, String) -> RoomSample?)?
    var onStatus: (@MainActor (ARStatus) -> Void)?
    var onStats: (@MainActor (HeatmapStats) -> Void)?
    /// The coordinate frame is no longer valid, so a running scan has to end.
    var onFrameLost: (@MainActor () -> Void)?

    let view = ARSCNView()
    private(set) var frameId: String?
    var options = VisualizationOptions() {
        didSet { if options != oldValue { applyOptions(rebuild: options.heatmap != oldValue.heatmap) } }
    }

    private struct Marker {
        let anchor: ARAnchor
        let node: SCNNode
        let sample: RoomSample
        var position: Vec3
    }

    private var markers: [Marker] = []
    private let markerRoot = SCNNode()
    private let cellRoot = SCNNode()
    private var geometries: [String: SCNGeometry] = [:]
    private var status = ARStatus()
    private var lastField: [SpatialValue] = []
    private var nextFieldMs: Int64 = 0
    private var fieldBusy = false
    private var generation = 0

    override init() {
        super.init()
        view.session.delegate = self
        view.autoenablesDefaultLighting = true
        view.scene.rootNode.addChildNode(cellRoot)
        view.scene.rootNode.addChildNode(markerRoot)
        applyOptions(rebuild: false)
    }

    func run() {
        guard Self.isSupported else { return }
        clear()
        // A reset gives a new origin, so it is always a new coordinate frame.
        frameId = CoordinateSource.newArkitFrameId()
        report(ARStatus(message: "Mencari tracking AR…", guidance: "Arahkan kamera ke permukaan bertekstur dan gerakkan perlahan."))
        let configuration = ARWorldTrackingConfiguration()
        configuration.worldAlignment = .gravity
        view.session.run(configuration, options: [.resetTracking, .removeExistingAnchors])
    }

    func pause() {
        frameId = nil
        view.session.pause()
        clear()
        onFrameLost?()
    }

    func clear() {
        markers.forEach { view.session.remove(anchor: $0.anchor) }
        markers = []
        markerRoot.childNodes.forEach { $0.removeFromParentNode() }
        dropField()
        reportStats()
    }

    // MARK: ARSessionDelegate

    func session(_ session: ARSession, didUpdate frame: ARFrame) {
        guard let frameId else { return }
        report(Self.status(frame.camera.trackingState))
        guard case .normal = frame.camera.trackingState else { return }
        // The measurement belongs to the phone position, not to a point in front of it.
        let t = frame.camera.transform.columns.3
        if let sample = onPose?(Vec3(t.x, t.y, t.z), frameId) { addMarker(sample, at: frame.camera.transform) }
        updateFieldIfNeeded()
    }

    func session(_ session: ARSession, didUpdate anchors: [ARAnchor]) {
        for anchor in anchors {
            guard let i = markers.firstIndex(where: { $0.anchor.identifier == anchor.identifier }) else { continue }
            let t = anchor.transform.columns.3
            markers[i].position = Vec3(t.x, t.y, t.z)
            markers[i].node.simdPosition = SIMD3(t.x, t.y, t.z)
        }
    }

    func session(_ session: ARSession, didFailWithError error: Error) {
        frameId = nil
        clear()
        onFrameLost?()
        if (error as? ARError)?.code == .cameraUnauthorized {
            report(ARStatus(message: "Akses kamera ditolak", guidance: "Izinkan kamera di Pengaturan, atau gunakan Manual 2D.",
                            canRetry: true, cameraDenied: true))
        } else {
            report(ARStatus(message: "AR tidak tersedia", guidance: "Tutup aplikasi lain yang memakai kamera, lalu coba ulang. Riwayat tetap dapat dibuka.",
                            canRetry: true))
        }
    }

    func sessionWasInterrupted(_ session: ARSession) {
        frameId = nil
        onFrameLost?()
        report(ARStatus(message: "AR dijeda"))
    }

    func sessionInterruptionEnded(_ session: ARSession) { run() }

    private static func status(_ state: ARCamera.TrackingState) -> ARStatus {
        switch state {
        case .normal: return ARStatus(message: "Tracking AR aktif", tracking: true)
        case .notAvailable: return ARStatus(message: "Tracking belum tersedia", guidance: "Tunggu beberapa saat, lalu coba ulang kamera.", canRetry: true)
        case .limited(.excessiveMotion): return ARStatus(message: "Gerakan terlalu cepat", guidance: "Gerakkan iPhone lebih perlahan dan tunggu posisi stabil.")
        case .limited(.insufficientFeatures): return ARStatus(message: "Fitur visual kurang", guidance: "Tambah cahaya dan arahkan kamera ke permukaan bertekstur, bukan dinding polos atau cermin.")
        default: return ARStatus(message: "Mencari tracking AR…", guidance: "Arahkan kamera ke permukaan bertekstur dan gerakkan perlahan.")
        }
    }

    private func report(_ new: ARStatus) {
        guard new != status else { return }
        status = new
        onStatus?(new)
    }

    // MARK: Drawing

    private func addMarker(_ sample: RoomSample, at transform: simd_float4x4) {
        // Older samples stay in the session; only their anchors are released.
        if markers.count >= SpatialHeatmap.maxSamples {
            let old = markers.removeFirst()
            view.session.remove(anchor: old.anchor)
            old.node.removeFromParentNode()
        }
        let anchor = ARAnchor(name: "sample", transform: transform)
        view.session.add(anchor: anchor)
        let node = SCNNode(geometry: geometry("marker", sample.mode, sample.reading.unit, sample.reading.value ?? 0))
        node.simdPosition = SIMD3(sample.x, sample.y, sample.z)
        node.simdScale = SIMD3(repeating: Float(options.radiusM))
        markerRoot.addChildNode(node)
        markers.append(Marker(anchor: anchor, node: node, sample: sample, position: Vec3(sample.x, sample.y, sample.z)))
        reportStats()
    }

    private func applyOptions(rebuild: Bool) {
        cellRoot.opacity = options.opacity
        markerRoot.isHidden = options.heatmap && !options.showMeasured
        for m in markers { m.node.simdScale = SIMD3(repeating: Float(options.radiusM)) }
        if rebuild { dropField(); reportStats() }
    }

    private func dropField() {
        generation += 1
        lastField = []
        cellRoot.childNodes.forEach { $0.removeFromParentNode() }
    }

    private func updateFieldIfNeeded() {
        let now = Monotonic.nowMs
        guard options.heatmap, !fieldBusy, now >= nextFieldMs, markers.count >= 2 else { return }
        let values = markers.map { SpatialValue(index: $0.sample.index, position: $0.position, value: $0.sample.reading.value ?? 0) }
        let same = values.count == lastField.count && zip(values, lastField).allSatisfy {
            $0.index == $1.index && $0.value == $1.value && $0.position.distanceSquared($1.position) <= 0.0009
        }
        guard !same else { return }
        lastField = values
        nextFieldMs = now + 500
        fieldBusy = true
        let wanted = generation
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            let cells = SpatialHeatmap.build(values)
            DispatchQueue.main.async {
                guard let self else { return }
                self.fieldBusy = false
                if self.generation == wanted { self.draw(cells) }
            }
        }
    }

    private func draw(_ cells: [HeatCell]) {
        guard let sample = markers.first?.sample else { return }
        cellRoot.childNodes.forEach { $0.removeFromParentNode() }
        for cell in cells {
            let node = SCNNode(geometry: geometry("cell", sample.mode, sample.reading.unit, cell.value))
            node.simdPosition = SIMD3(cell.position.x, cell.position.y, cell.position.z)
            node.constraints = [SCNBillboardConstraint()]
            cellRoot.addChildNode(node)
        }
        reportStats()
    }

    private func reportStats() {
        onStats?(HeatmapStats(measured: markers.count, estimated: cellRoot.childNodes.count))
    }

    /// Geometry is shared between nodes of nearly the same colour, so SceneKit has few materials to manage.
    private func geometry(_ kind: String, _ mode: ScanMode, _ unit: String, _ value: Double) -> SCNGeometry {
        let scale = HeatmapPalette.scale(mode, unit: unit)
        let step = (scale.normalized(value) * 32).rounded()
        let key = "\(kind)-\(Int(step))"
        if let known = geometries[key] { return known }
        let t = step / 32
        let shown = t <= 0.5 ? scale.favorable + (scale.middle - scale.favorable) * t * 2
            : scale.middle + (scale.unfavorable - scale.middle) * (t - 0.5) * 2
        let color = UIColor(Color(rgb: HeatmapPalette.color(mode, unit: unit, value: shown)))
        let material = SCNMaterial()
        material.diffuse.contents = color
        let result: SCNGeometry
        if kind == "marker" {
            let sphere = SCNSphere(radius: 1)
            sphere.segmentCount = 20
            result = sphere
        } else {
            material.lightingModel = .constant
            material.transparent.contents = Self.splat
            material.transparencyMode = .aOne
            material.writesToDepthBuffer = false
            result = SCNPlane(width: 0.34, height: 0.34)
        }
        result.materials = [material]
        geometries[key] = result
        return result
    }

    private static let splat: UIImage = {
        let size = CGSize(width: 64, height: 64)
        let format = UIGraphicsImageRendererFormat()
        format.opaque = false
        format.scale = 1
        return UIGraphicsImageRenderer(size: size, format: format).image { context in
            let colors = [UIColor(white: 1, alpha: 0.85).cgColor, UIColor(white: 1, alpha: 0).cgColor] as CFArray
            guard let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors, locations: [0, 1]) else { return }
            let center = CGPoint(x: 32, y: 32)
            context.cgContext.drawRadialGradient(gradient, startCenter: center, startRadius: 0, endCenter: center, endRadius: 32, options: [])
        }
    }()
}

struct ARCameraView: UIViewRepresentable {
    let controller: ARScanController
    let options: VisualizationOptions

    func makeUIView(context: Context) -> UIView {
        // The ARSCNView outlives this wrapper, so it is hosted in a container instead of returned.
        let host = UIView()
        controller.view.frame = host.bounds
        controller.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        host.addSubview(controller.view)
        return host
    }

    func updateUIView(_ uiView: UIView, context: Context) { controller.options = options }
}
