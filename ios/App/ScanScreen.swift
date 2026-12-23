import SwiftUI

struct ScanScreen: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.scenePhase) private var phase
    @Environment(\.verticalSizeClass) private var heightClass
    @Environment(\.openURL) private var openURL
    @AppStorage("scan_mode") private var savedMode = ScanMode.sound.rawValue
    @AppStorage("prefer_manual") private var preferManual = false
    @AppStorage("session_name") private var sessionName = ""
    @AppStorage("local_host") private var host = ""
    @AppStorage("local_port") private var port = "443"
    @AppStorage("sound_offset") private var offsetText = ""
    @AppStorage("visual_heatmap") private var heatmap = true
    @AppStorage("visual_opacity") private var opacity = 0.65
    @AppStorage("visual_radius") private var radius = 0.075
    @AppStorage("visual_measured") private var showMeasured = true
    @State private var sheet: Sheet?
    @State private var focus = false

    private enum Sheet: String, Identifiable { case settings, history, visual; var id: String { rawValue } }

    private var useAR: Bool {
        if let active = model.active { return active.coordinateSource == .arkit }
        return ARScanController.isSupported && !preferManual
    }
    private var selectedMode: ScanMode {
        ScanMode(rawValue: savedMode).flatMap { ScanMode.recordable.contains($0) ? $0 : nil } ?? .sound
    }
    private var mode: ScanMode { model.active?.mode ?? selectedMode }
    private var unit: String { mode == .sound ? (Double(offsetText) == nil ? "dBFS" : "dB SPL (est.)") : "ms" }
    private var lastSession: ScanSession? {
        model.active ?? model.sessions.first { $0.mode == mode && $0.coordinateSource == (useAR ? .arkit : .manual) }
    }

    var body: some View {
        ZStack {
            if useAR {
                ARCameraView(controller: model.ar, options: VisualizationOptions(
                    heatmap: heatmap, opacity: opacity, radiusM: radius, showMeasured: showMeasured))
                    .ignoresSafeArea()
                    .accessibilityHidden(true)
            } else {
                Color(.systemGroupedBackground).ignoresSafeArea()
            }
            // Side by side in landscape on iPhone, where a stacked layout would hide the stop button.
            let layout = heightClass == .compact ? AnyLayout(HStackLayout(alignment: .bottom, spacing: 10))
                : AnyLayout(VStackLayout(spacing: 10))
            layout {
                ScrollView {
                    VStack(spacing: 10) {
                        header
                        if !useAR { ManualPanel(session: lastSession) }
                        messages
                    }
                }
                .scrollBounceBehavior(.basedOnSize)
                controls.frame(maxWidth: heightClass == .compact ? 300 : .infinity)
            }
            .frame(maxWidth: 760)
            .padding(12)
            .environment(\.overCamera, useAR)
        }
        .onAppear { if useAR { model.ar.run() } }
        .onChange(of: useAR) { _, on in
            focus = false
            if on { model.ar.run() } else { model.ar.pause() }
        }
        .onChange(of: phase) { _, now in
            // The sensor position is unknown while the app is away, so a scan never continues in background.
            if now == .background { model.stopScan() }
        }
        .sheet(item: $sheet) { item in
            switch item {
            case .settings: SettingsView(mode: selectedMode)
            case .history: HistoryView()
            case .visual: VisualSettingsView().presentationDetents([.medium, .large])
            }
        }
    }

    private var header: some View {
        Panel {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text("RoomSense").font(.title3.bold())
                    HStack(spacing: 6) {
                        Circle().fill(!useAR || model.arStatus.tracking ? .green : .orange).frame(width: 8, height: 8)
                        Text(useAR ? model.arStatus.message : "Manual 2D").font(.caption)
                    }
                }
                Spacer()
                if useAR {
                    icon(focus ? "arrow.down.right.and.arrow.up.left" : "arrow.up.left.and.arrow.down.right",
                         focus ? "Tampilkan kontrol lengkap" : "Mode fokus kamera") { focus.toggle() }
                }
                if !focus {
                    icon("clock.arrow.circlepath", "Riwayat sesi") { sheet = .history }.disabled(model.scanning)
                    icon("gearshape", "Pengaturan scan") { sheet = .settings }.disabled(model.scanning)
                }
            }
            if focus {
                HStack {
                    LiveValue(mode: mode).font(.title3.bold())
                    Spacer()
                    Text("\(lastSession?.samples.count ?? 0) titik").font(.callout)
                }
            } else {
                if ARScanController.isSupported {
                    Picker("Cara mengukur", selection: $preferManual) {
                        Text("AR 3D").tag(false)
                        Text("Manual 2D").tag(true)
                    }
                    .pickerStyle(.segmented).disabled(model.scanning)
                } else {
                    Text("Perangkat ini tidak mendukung ARKit. Pengukuran manual tetap tersedia.")
                        .font(.caption).foregroundStyle(.secondary)
                }
                HStack {
                    Menu {
                        Picker("Mode", selection: $savedMode) {
                            ForEach(ScanMode.recordable) { Text($0.label).tag($0.rawValue) }
                        }
                    } label: {
                        Label(mode.label, systemImage: "chevron.up.chevron.down").font(.subheadline.weight(.medium))
                    }
                    .disabled(model.scanning)
                    .accessibilityIdentifier("mode")
                    Spacer()
                    if useAR { icon("slider.horizontal.3", "Pengaturan visualisasi AR") { sheet = .visual } }
                }
                HStack(alignment: .firstTextBaseline) {
                    VStack(alignment: .leading) {
                        LiveValue(mode: mode).font(.title.bold())
                        Text(sourceText).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                    Spacer()
                    VStack(alignment: .trailing) {
                        Text("\(lastSession?.samples.count ?? 0)").font(.title.bold()).monospacedDigit()
                        Text("Titik sesi").font(.caption).foregroundStyle(.secondary)
                    }
                }
                if model.scanning && !model.reading.detail.isEmpty {
                    Text(model.reading.detail).font(.caption).foregroundStyle(.secondary)
                }
                MetricLegend(mode: mode, unit: unit)
                if useAR {
                    Text(heatmap ? "\(model.heatStats.measured) titik asli · \(model.heatStats.estimated) sel estimasi" : "\(model.heatStats.measured) titik aktif")
                        .font(.caption2).foregroundStyle(.secondary)
                }
            }
        }
    }

    private var sourceText: String {
        switch mode {
        case .sound: return Double(offsetText) == nil ? "dBFS · belum dikalibrasi" : "dB SPL estimasi"
        case .tcpPublic: return "TCP · 1.1.1.1:443"
        case .tcpLocal: return host.isEmpty ? "TCP · atur target di Pengaturan" : "TCP · \(host):\(port)"
        case .wifiRssi: return "Hanya dari Android"
        }
    }

    @ViewBuilder private var messages: some View {
        if useAR, !model.arStatus.tracking, !focus, let guidance = model.arStatus.guidance {
            Panel {
                Text(guidance).font(.subheadline)
                HStack {
                    if model.arStatus.canRetry { Button("Coba ulang kamera") { model.ar.run() } }
                    if model.arStatus.cameraDenied {
                        Button("Buka Pengaturan") { URL(string: UIApplication.openSettingsURLString).map { openURL($0) } }
                    }
                }
            }
        }
        if let error = model.storageError {
            Panel {
                Label(error, systemImage: "exclamationmark.triangle").font(.subheadline).foregroundStyle(.red)
                if model.ready { Button("Coba simpan lagi") { model.save() } }
            }
        }
        if let notice = model.notice { Panel { Text(notice).font(.subheadline) } }
    }

    private var controls: some View {
        Panel {
            if let session = lastSession, !focus {
                Text(session.name).font(.subheadline.weight(.semibold)).lineLimit(1)
                if let s = session.samples.last {
                    HStack {
                        Circle().fill(Color.metric(s)).frame(width: 10, height: 10)
                        Text("Titik #\(s.index) · \(s.reading.displayText)").font(.caption)
                    }
                }
                if session.endedAt != nil && !session.samples.isEmpty { ExportButtons(session: session) }
                if model.scanning && useAR {
                    Text("Bergerak perlahan. Satu titik diambil setiap 0,4 m.").font(.caption).foregroundStyle(.secondary)
                }
            }
            Button(action: toggle) {
                Label(model.scanning ? "Akhiri scan" : "Mulai scan", systemImage: model.scanning ? "stop.fill" : "play.fill")
                    .frame(maxWidth: .infinity, minHeight: 34)
            }
            .buttonStyle(.borderedProminent)
            .tint(model.scanning ? Color.red : Color.brand)
            .disabled(!model.scanning && !model.canStart)
        }
    }

    private func toggle() {
        if model.scanning { return model.stopScan() }
        do {
            let target: TcpTarget?
            switch selectedMode {
            case .tcpPublic: target = try TcpTarget(host: "1.1.1.1", port: 443)
            case .tcpLocal: target = try TcpTarget(host: host, port: Int(port) ?? 0)
            default: target = nil
            }
            Task {
                await model.startScan(mode: selectedMode, name: sessionName, offsetDb: Double(offsetText),
                                      target: target, manual: !useAR)
            }
        } catch {
            model.notice = error.localizedDescription
            sheet = .settings
        }
    }

    private func icon(_ name: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: name).font(.body.weight(.medium)).frame(width: 40, height: 44) }
            .accessibilityLabel(label)
    }
}

/// Redraws on a timer, so that a reading that stops arriving is not shown as current.
struct LiveValue: View {
    @EnvironmentObject private var model: AppModel
    let mode: ScanMode

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
            Text(text).monospacedDigit().accessibilityIdentifier("reading")
        }
    }

    private var text: String {
        guard model.scanning else { return "—" }
        let r = model.reading
        if r.status == .valid && !r.isFresh(nowMs: Monotonic.nowMs, maxAgeMs: mode.maxReadingAgeMs) { return "Menunggu" }
        return r.displayText
    }
}

struct ManualPanel: View {
    @EnvironmentObject private var model: AppModel
    let session: ScanSession?
    @State private var x = "0"
    @State private var z = "0"
    @FocusState private var editing: String?

    var body: some View {
        let points = session.map(SpatialReview.eligible) ?? []
        let position = ManualPosition(x: x, z: z)
        Panel {
            Text("Pemetaan 2D manual").font(.headline)
            Text("Tentukan titik asal (0,0) di ruangan. Ukur jarak X dan Z dalam meter dari titik itu, pindahkan perangkat, tunggu pembacaan stabil, lalu simpan titik.")
                .font(.caption).foregroundStyle(.secondary)
            if model.scanning {
                HStack {
                    field("X (m)", $x)
                    field("Z (m)", $z)
                }
                if editing != nil { Button("Selesai mengetik") { editing = nil }.font(.callout) }
                if position == nil { Text("Masukkan angka hingga ±1.000 m.").font(.caption).foregroundStyle(.red) }
                TimelineView(.periodic(from: .now, by: 0.5)) { _ in
                    let ok = model.active.map { SampleCapture.canCapture(session: $0, reading: model.reading, nowMs: Monotonic.nowMs) } ?? false
                    Button {
                        editing = nil
                        if let position { model.recordManual(position) }
                    } label: { Text(ok ? "Simpan titik pengukuran" : "Menunggu pembacaan baru…").frame(maxWidth: .infinity) }
                        .buttonStyle(.bordered)
                        .disabled(position == nil || !ok)
                        .accessibilityIdentifier("savePoint")
                }
            }
            PointMap(points: points, projection: .top, selectedId: points.last?.id).frame(height: 210)
            if let p = points.last {
                Text("Titik #\(p.index) · X \(fixed(Double(p.x), 2)), Z \(fixed(Double(p.z), 2)) m · \(p.reading.displayText)").font(.caption)
            }
            Text("Posisi tidak dilacak kamera. Warna adalah nilai sampel asli, bukan estimasi area.")
                .font(.caption2).foregroundStyle(.secondary)
        }
    }

    private func field(_ title: String, _ text: Binding<String>) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.caption2).foregroundStyle(.secondary)
            HStack(spacing: 4) {
                TextField(title, text: text)
                    .keyboardType(.decimalPad).textFieldStyle(.roundedBorder).focused($editing, equals: title)
                    .accessibilityIdentifier(title)
                // The decimal pad has no minus key.
                Button("±") { text.wrappedValue = Self.negated(text.wrappedValue) }
                    .buttonStyle(.bordered).accessibilityLabel("Balik tanda \(title)")
            }
        }
    }

    private static func negated(_ text: String) -> String { text.hasPrefix("-") ? String(text.dropFirst()) : "-" + text }
}
