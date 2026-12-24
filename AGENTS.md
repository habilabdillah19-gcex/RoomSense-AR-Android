# RoomSense AR v3 (Android APK + Live ARCore + Export CSV/JSON + Signed Release)

- Stack: Kotlin, Jetpack Compose, ARCore (`com.google.ar:core:1.58.0`), OpenGL ES (`GLSurfaceView`), `AudioRecord`, TCP `Socket`, `FileProvider`.
- Build: GitHub Actions `ubuntu-latest` -> Debug & Signed Release APK.
- iOS (`ios/`): SwiftUI, ARKit/SceneKit, AVAudioEngine, Network.framework, XcodeGen, iOS 17+. Build: `.github/workflows/build-ios.yml` -> unsigned IPA.
- `ios/Core` is pure Foundation and mirrors the Kotlin logic. Test it on Linux with `swift test --package-path ios/Core`.
- JSON v1 is shared by both apps. A format or rule change must land in Kotlin and Swift together, with `shared/*.json` updated.
