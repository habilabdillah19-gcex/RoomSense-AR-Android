import SwiftUI
import UniformTypeIdentifiers

struct HistoryView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var filter: ScanMode?
    @State private var importing = false
    @State private var backup: JSONDocument?
    @State private var exporting = false

    private var shown: [ScanSession] {
        let q = query.trimmingCharacters(in: .whitespaces)
        return model.sessions.filter {
            (filter == nil || $0.mode == filter) &&
                (q.isEmpty || $0.name.localizedCaseInsensitiveContains(q) || localDate($0.startedAt).localizedCaseInsensitiveContains(q) || $0.startedAt.contains(q))
        }
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker("Mode", selection: $filter) {
                        Text("Semua mode").tag(ScanMode?.none)
                        ForEach(ScanMode.allCases) { Text($0.label).tag(Optional($0)) }
                    }
                    if shown.isEmpty {
                        Text(model.sessions.isEmpty ? "Belum ada sesi. Mulai scan atau impor backup." : "Tidak ada sesi yang cocok.")
                            .foregroundStyle(.secondary)
                    }
                    ForEach(shown) { session in
                        NavigationLink(value: session.id) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(session.name).fontWeight(.semibold)
                                Text("\(session.mode.shortLabel) · \(session.samples.count) titik · \(localDate(session.startedAt))").font(.caption)
                                Text(session.coordinateSource.title).font(.caption2).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                Section {
                    Button("Backup semua sesi", systemImage: "square.and.arrow.up.on.square") {
                        Task {
                            backup = await model.makeBackup()
                            exporting = backup != nil
                        }
                    }
                    .disabled(model.sessions.isEmpty || model.transfer.busy)
                    Button("Impor JSON", systemImage: "square.and.arrow.down") {
                        model.clearTransferMessage()
                        importing = true
                    }
                    .disabled(!model.canStart)
                    if model.transfer.busy { ProgressView().frame(maxWidth: .infinity) }
                    if let message = model.transfer.message {
                        Text(message).font(.footnote).foregroundStyle(model.transfer.isError ? Color.red : Color.secondary)
                    }
                } header: { Text("Backup & pemulihan") } footer: {
                    Text("File JSON yang sama dapat dibuka di RoomSense Android 3.6.0 ke atas. Sesi yang sudah ada tidak ditimpa. Batas: 16 MiB, 1.000 sesi, 30.000 titik.")
                }
            }
            .searchable(text: $query, prompt: "Cari nama atau tanggal")
            .navigationTitle("Riwayat sesi").navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Tutup") { dismiss() } }
            .navigationDestination(for: String.self) { id in
                if let session = model.sessions.first(where: { $0.id == id }) { SessionDetailView(session: session) }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.json, .plainText]) { result in
                Task { await model.importFile(result) }
            }
            .fileExporter(isPresented: $exporting, document: backup, contentType: .json,
                          defaultFilename: "RoomSense-backup-\(IsoTime.now().prefix(10))") { model.finishBackup($0) }
        }
    }
}

struct SessionDetailView: View {
    @EnvironmentObject private var model: AppModel
    @Environment(\.dismiss) private var dismiss
    let session: ScanSession
    @State private var confirmDelete = false

    var body: some View {
        List {
            Section {
                LabeledContent("Mode", value: session.mode.label)
                LabeledContent("Mulai", value: localDate(session.startedAt))
                LabeledContent("Selesai", value: session.endedAt.map(localDate) ?? "Berjalan")
                LabeledContent("Koordinat", value: session.coordinateSource.title)
            }
            ForEach(SessionSummary.calculate(session.samples), id: \.unit) { summary in
                Section("\(summary.count) titik terukur") { SummaryRow(summary: summary) }
            }
            Section {
                NavigationLink("Tinjauan spasial") { ReviewView(session: session) }.disabled(session.samples.isEmpty)
                NavigationLink("Bandingkan dengan sesi lain") { ComparisonPicker(session: session) }
                    .disabled(SessionComparison.candidates(for: session, in: model.sessions).isEmpty)
            }
            if !session.samples.isEmpty { Section("Ekspor") { ExportButtons(session: session) } }
            Section { Button("Hapus sesi", role: .destructive) { confirmDelete = true }.disabled(model.transfer.busy) }
        }
        .navigationTitle(session.name).navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Hapus sesi ini?", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("Hapus", role: .destructive) { model.delete(session.id); dismiss() }
        } message: { Text("Semua sampel sesi ini dihapus dari perangkat. File yang sudah dibagikan tidak terhapus.") }
    }
}

struct ReviewView: View {
    let session: ScanSession
    @State private var chosenUnit: String?
    @State private var projection = ReviewProjection.top
    @State private var selectedId: String?
    @State private var zoom = 1.0
    @State private var pan = CGSize.zero
    @State private var showArea = true
    @State private var field = FloorField()
    @GestureState private var drag = CGSize.zero
    @GestureState private var pinch = 1.0

    var body: some View {
        let all = SpatialReview.eligible(session)
        let units = all.reduce(into: [String]()) { if !$0.contains($1.reading.unit) { $0.append($1.reading.unit) } }
        let unit = chosenUnit ?? units.first ?? ""
        let points = all.filter { $0.reading.unit == unit }
        let extreme = SpatialReview.extreme(points, session.mode)
        let index = points.firstIndex { $0.id == selectedId } ?? points.firstIndex { $0.id == extreme?.id }
        let manual = session.coordinateSource == .manual
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if units.count > 1 {
                    Picker("Unit", selection: Binding(get: { unit }, set: { chosenUnit = $0; reset() })) {
                        ForEach(units, id: \.self) { Text($0) }
                    }
                }
                if !manual {
                    Picker("Proyeksi", selection: $projection) { ForEach(ReviewProjection.allCases) { Text($0.label).tag($0) } }
                        .pickerStyle(.segmented)
                        .onChange(of: projection) { reset() }
                }
                PointMap(points: points, projection: manual ? .top : projection,
                         selectedId: index.map { points[$0].id }, extremeId: extreme?.id, showLinks: !manual,
                         zoom: min(max(zoom * pinch, 1), 4),
                         pan: CGSize(width: pan.width + drag.width, height: pan.height + drag.height),
                         field: field, onSelect: { selectedId = $0.id })
                    .task(id: "\(unit)-\(showArea)") {
                        field = manual && showArea
                            ? await Task.detached { FloorMap.build(points, in: FloorMap.reviewBounds(points)) }.value : FloorField()
                    }
                    .frame(height: 330)
                    .gesture(DragGesture(minimumDistance: 8)
                        .updating($drag) { value, state, _ in state = value.translation }
                        .onEnded { pan.width += $0.translation.width; pan.height += $0.translation.height })
                    .simultaneousGesture(MagnifyGesture()
                        .updating($pinch) { value, state, _ in state = value.magnification }
                        .onEnded { zoom = min(max(zoom * $0.magnification, 1), 4) })
                if manual { Toggle("Estimasi area di sekitar titik", isOn: $showArea).font(.callout) }
                HStack {
                    Text("\(fixed(zoom))×").font(.callout).monospacedDigit()
                    Slider(value: $zoom, in: 1...4) { Text("Zoom") }
                    Button("Reset", action: reset)
                }
                MetricLegend(mode: session.mode, unit: unit)
                if let index {
                    let s = points[index]
                    GroupBox {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(s.reading.displayText).font(.title2.bold())
                            Text(manual ? "X \(fixed(Double(s.x), 2)) · Z \(fixed(Double(s.z), 2)) m (manual)"
                                 : "X \(fixed(Double(s.x), 2)) · Y \(fixed(Double(s.y), 2)) · Z \(fixed(Double(s.z), 2)) m").font(.callout)
                            Text(s.timestampIso).font(.caption).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    } label: { Text("Titik #\(s.index)\(s.id == extreme?.id ? " · nilai ekstrem" : "")") }
                    HStack {
                        Button { select(points[index - 1]) } label: { Text("Sebelumnya").frame(maxWidth: .infinity) }.disabled(index == 0)
                        Button { select(points[index + 1]) } label: { Text("Berikutnya").frame(maxWidth: .infinity) }.disabled(index == points.count - 1)
                    }
                    .buttonStyle(.bordered)
                    Button { select(extreme) } label: { Text(extremeLabel).frame(maxWidth: .infinity) }.buttonStyle(.borderedProminent)
                }
                Text(manual ? "Lingkaran adalah sampel asli dengan posisi dari pengguna. Area transparan adalah estimasi dari titik terdekat dan tidak memperhitungkan dinding."
                     : "Jejak sampel lokal, bukan denah atau GPS. Garis hanya menghubungkan sampel berurutan yang berdekatan.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            .padding()
        }
        .navigationTitle("Tinjauan spasial").navigationBarTitleDisplayMode(.inline)
    }

    private var extremeLabel: String {
        switch session.mode {
        case .wifiRssi: return "Lihat sinyal terlemah"
        case .sound: return "Lihat level tertinggi"
        default: return "Lihat latensi tertinggi"
        }
    }

    private func select(_ sample: RoomSample?) { selectedId = sample?.id; reset() }
    private func reset() { zoom = 1; pan = .zero }
}

struct ComparisonPicker: View {
    @EnvironmentObject private var model: AppModel
    let session: ScanSession

    var body: some View {
        List(SessionComparison.candidates(for: session, in: model.sessions)) { other in
            NavigationLink {
                ComparisonView(a: session, b: other)
            } label: {
                VStack(alignment: .leading) {
                    Text(other.name).fontWeight(.semibold)
                    Text("\(other.samples.count) titik · \(localDate(other.startedAt))").font(.caption)
                }
            }
        }
        .navigationTitle("Pilih pembanding").navigationBarTitleDisplayMode(.inline)
    }
}

struct ComparisonView: View {
    let a: ScanSession
    let b: ScanSession

    var body: some View {
        List {
            if let r = SessionComparison(a, b) {
                let pair = SessionComparison.ordered(a, b)
                Section {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(r.verdict == .better ? "Rata-rata membaik" : r.verdict == .worse ? "Rata-rata memburuk" : "Rata-rata hampir sama")
                            .font(.headline)
                        Text(signed(r.meanDelta, r.deltaUnit)).font(.largeTitle.bold())
                        Text("Titik terburuk: \(fixed(r.worstBefore)) menjadi \(fixed(r.worstAfter)) \(r.unit) (\(signed(r.worstDelta, r.deltaUnit)))").font(.callout)
                    }
                }
                side("Sebelum", pair.before, r.before, r.bandsBefore)
                side("Sesudah", pair.after, r.after, r.bandsAfter)
                Section {
                    Text("Hanya sebaran nilai yang dibandingkan. Titik asal tiap sesi berbeda, jadi posisi titik tidak dicocokkan. Agar adil, lewati rute yang sama pada kedua sesi.")
                    Text("Selisih rata-rata di bawah \(short(SessionComparison.similarWithin(a.mode))) \(r.deltaUnit) dianggap hampir sama. Ini aturan tampilan, bukan uji statistik.")
                }
                .font(.footnote).foregroundStyle(.secondary)
            } else {
                Text("Kedua sesi tidak memiliki unit yang sama.")
            }
        }
        .navigationTitle("Bandingkan sesi").navigationBarTitleDisplayMode(.inline)
    }

    private func signed(_ value: Double, _ unit: String) -> String { String(format: "%+.1f ", value) + unit }

    private func side(_ title: String, _ session: ScanSession, _ summary: SessionSummary, _ bands: BandShare) -> some View {
        let shares = [("Baik", bands.good, HeatmapPalette.cool), ("Sedang", bands.fair, HeatmapPalette.mid), ("Buruk", bands.poor, HeatmapPalette.hot)]
        let text = shares.map { "\($0.0) \(Int(($0.1 * 100).rounded()))%" }.joined(separator: " · ")
        return Section(title) {
            VStack(alignment: .leading, spacing: 8) {
                Text(session.name).fontWeight(.semibold)
                Text("\(localDate(session.startedAt)) · \(summary.count) titik").font(.caption).foregroundStyle(.secondary)
                SummaryRow(summary: summary)
                GeometryReader { geo in
                    HStack(spacing: 0) {
                        ForEach(shares, id: \.0) { Color(rgb: $0.2).frame(width: geo.size.width * $0.1) }
                    }
                }
                .frame(height: 10).clipShape(Capsule()).accessibilityHidden(true)
                Text(text).font(.caption)
            }
        }
    }
}
