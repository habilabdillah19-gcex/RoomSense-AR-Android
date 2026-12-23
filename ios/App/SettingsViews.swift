import SwiftUI

struct SettingsView: View {
    let mode: ScanMode
    @Environment(\.dismiss) private var dismiss
    @AppStorage("theme") private var theme = "SYSTEM"
    @AppStorage("session_name") private var sessionName = ""
    @AppStorage("local_host") private var host = ""
    @AppStorage("local_port") private var port = "443"
    @AppStorage("sound_offset") private var offsetText = ""
    @State private var raw = ""
    @State private var reference = ""
    @State private var error: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("Sesi berikutnya") {
                    TextField("Nama sesi (opsional)", text: $sessionName)
                        .onChange(of: sessionName) { _, new in if new.count > 80 { sessionName = String(new.prefix(80)) } }
                }
                Section {
                    TextField("IP atau hostname", text: $host)
                        .textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                    TextField("Port TCP", text: $port).keyboardType(.numberPad)
                    if mode == .tcpLocal, (try? TcpTarget(host: host, port: Int(port) ?? 0)) == nil {
                        Text("Isi hostname atau IP dan port 1–65535.").font(.caption).foregroundStyle(.red)
                    }
                } header: { Text("Target latensi lokal") } footer: {
                    Text("Gunakan perangkat milik Anda dengan layanan TCP aktif pada port tersebut.")
                }
                Section {
                    TextField("dBFS yang terbaca, misalnya -42", text: $raw).keyboardType(.numbersAndPunctuation)
                    TextField("dB SPL alat referensi", text: $reference).keyboardType(.decimalPad)
                    Button("Hitung dan simpan offset", action: calibrate).disabled(raw.isEmpty || reference.isEmpty)
                    if let error { Text(error).font(.caption).foregroundStyle(.red) }
                    if let offset = Double(offsetText) {
                        LabeledContent("Offset aktif", value: String(format: "%+.1f dB", offset))
                        Button("Hapus kalibrasi", role: .destructive) { offsetText = "" }
                    }
                } header: { Text("Kalibrasi suara") } footer: {
                    Text("Catat kedua nilai pada posisi dan waktu yang sama. Hasilnya estimasi, bukan pengukuran tersertifikasi.")
                }
                Section("Tema") {
                    Picker("Tema", selection: $theme) {
                        Text("Sistem").tag("SYSTEM")
                        Text("Terang").tag("LIGHT")
                        Text("Gelap").tag("DARK")
                    }
                    .pickerStyle(.segmented)
                }
                Section("Wi-Fi") {
                    Text("iOS tidak memberi aplikasi biasa akses ke kekuatan sinyal Wi-Fi (RSSI). Sesi Wi-Fi dari RoomSense Android tetap dapat diimpor, ditinjau, dan dibandingkan di sini.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Pengaturan").navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Selesai") { dismiss() } }
        }
    }

    private func calibrate() {
        func number(_ text: String) -> Double? { Double(text.replacingOccurrences(of: ",", with: ".")) }
        guard let r = number(raw), (-120...0).contains(r), let ref = number(reference), (0...160).contains(ref) else {
            error = "Masukkan dBFS (-120 sampai 0) dan nilai referensi (0 sampai 160)."
            return
        }
        error = nil
        offsetText = String(ref - r)
        raw = ""
        reference = ""
    }
}

struct VisualSettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @AppStorage("visual_heatmap") private var heatmap = true
    @AppStorage("visual_opacity") private var opacity = 0.65
    @AppStorage("visual_radius") private var radius = 0.075
    @AppStorage("visual_measured") private var showMeasured = true

    var body: some View {
        NavigationStack {
            Form {
                Picker("Tampilan", selection: $heatmap) {
                    Text("Heatmap 3D").tag(true)
                    Text("Point cloud").tag(false)
                }
                .pickerStyle(.segmented)
                LabeledContent("Opasitas heatmap", value: "\(Int((opacity * 100).rounded()))%")
                Slider(value: $opacity, in: 0.15...1) { Text("Opasitas heatmap") }.disabled(!heatmap)
                LabeledContent("Diameter titik", value: "\(Int((radius * 200).rounded())) cm")
                Slider(value: $radius, in: 0.04...0.16) { Text("Diameter titik") }
                Toggle("Tampilkan titik asli pada heatmap", isOn: $showMeasured).disabled(!heatmap)
                Section {
                    Button("Reset visualisasi") { opacity = 0.65; radius = 0.075; showMeasured = true }
                } footer: {
                    Text("Area transparan adalah estimasi IDW di sekitar jalur pengukuran. Ekspor hanya memuat titik asli. Warna bukan ambang keselamatan.")
                }
            }
            .navigationTitle("Visualisasi AR").navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Selesai") { dismiss() } }
        }
    }
}
