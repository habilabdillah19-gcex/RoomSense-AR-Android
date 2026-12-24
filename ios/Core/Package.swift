// swift-tools-version:5.9
import PackageDescription

// Pure Foundation code. The app target compiles these sources directly; this package lets
// the same files be tested on Linux with `swift test`, without a Mac.
let package = Package(
    name: "RoomSenseCore",
    targets: [
        .target(name: "RoomSenseCore"),
        .testTarget(name: "RoomSenseCoreTests", dependencies: ["RoomSenseCore"])
    ]
)
