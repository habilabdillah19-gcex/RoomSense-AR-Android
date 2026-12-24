import Network
import SwiftUI

@main
struct RoomSenseApp: App {
    @StateObject private var model = RoomSenseApp.makeModel()
    @AppStorage("theme") private var theme = "SYSTEM"

    var body: some Scene {
        WindowGroup {
            ScanScreen()
                .environmentObject(model)
                .tint(Color.brand)
                .preferredColorScheme(theme == "LIGHT" ? .light : theme == "DARK" ? .dark : nil)
        }
    }

    @MainActor private static func makeModel() -> AppModel {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-demo") { return Demo.model() }
        #endif
        return AppModel()
    }
}

#if DEBUG
/// Sample history and a local TCP service for the simulator UI test. Not part of release builds.
enum Demo {
    private static var listener: NWListener?

    @MainActor static func model() -> AppModel {
        listener = try? NWListener(using: .tcp, on: 18080)
        listener?.newConnectionHandler = { $0.start(queue: .main) }
        listener?.start(queue: .main)
        let file = FileManager.default.temporaryDirectory.appending(path: "demo-\(UUID().uuidString).json")
        let store = SessionStore(file: file)
        try? store.save([wifi("Setelah router dipindah", -8, "2026-12-22T03:00:00Z"), wifi("Sebelum router dipindah", 6, "2026-12-22T01:00:00Z")])
        return AppModel(store: store)
    }

    private static func wifi(_ name: String, _ shift: Double, _ start: String) -> ScanSession {
        let id = UUID().uuidString.lowercased()
        return ScanSession(id: id, name: name, frameId: "demo", mode: .wifiRssi, startedAt: start, endedAt: start, samples: (0..<24).map { i in
            let x = Float(i % 6) * 0.6, z = Float(i / 6) * 0.6
            let value = -58 - shift - Double(x) * 3 - Double(z) * 5
            return RoomSample(sessionId: id, index: i + 1, timestampIso: start, mode: .wifiRssi,
                              reading: SensorReading(status: .valid, value: value, unit: "dBm", source: "demo", timestampIso: start),
                              x: x, y: 1.2, z: z)
        })
    }
}
#endif
