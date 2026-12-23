# RoomSense untuk iPhone dan iPad

SwiftUI + ARKit, iOS 17 ke atas. Seluruh pengukuran dan riwayat disimpan di perangkat.

| Fitur | Android | iOS |
|---|---|---|
| AR 3D, point cloud, heatmap IDW | ARCore | ARKit |
| Manual 2D | ya | ya |
| Suara (dBFS, offset kalibrasi) | ya | ya |
| Latensi TCP internet/lokal | ya | ya |
| Kekuatan sinyal Wi-Fi (RSSI) | ya | hanya lihat sesi impor; iOS tidak menyediakan datanya |
| Riwayat, tinjauan, perbandingan, CSV/JSON, backup | ya | ya |

## Struktur
- `Core/`: model, perhitungan, dan format file. Foundation murni, diuji di Linux/Windows/macOS dengan `swift test --package-path ios/Core`.
- `App/`: tampilan SwiftUI, ARKit, mikrofon, jaringan.
- `UITests/`: alur Manual 2D, tinjauan, dan perbandingan di simulator.
- `project.yml`: proyek Xcode dibuat dengan XcodeGen dan tidak disimpan di Git.

## Build tanpa Mac
Jalankan workflow **Build iOS (RoomSense)** di GitHub Actions, lalu unduh `RoomSense-iOS-unsigned-ipa`. iPhone menolak aplikasi tanpa tanda tangan, jadi IPA ditandatangani saat pemasangan, misalnya dengan Sideloadly di Windows dan Apple Account. Dengan akun gratis, aplikasi perlu dipasang ulang setiap 7 hari.

Menit runner macOS dihitung 10 kali lipat di repository privat. Karena itu workflow ini hanya berjalan bila `ios/` atau `shared/` berubah, dan job macOS baru dimulai setelah unit test di Linux lulus.

## Build di Mac
```
brew install xcodegen
cd ios && xcodegen generate && open RoomSense.xcodeproj
```
