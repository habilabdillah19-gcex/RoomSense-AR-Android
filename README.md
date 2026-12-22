# RoomSense AR v3 — revisi P0–P2

Aplikasi Android native untuk pemetaan spasial suara dan jaringan dengan Kotlin, Jetpack Compose, ARCore, dan OpenGL ES 2.0. Terpisah dari proyek GeoAR.

## Persyaratan
- Android API 26 ke atas, perangkat ARCore yang kompatibel dan Google Play Services for AR.
- API compile/target 35; Kotlin/Compose plugin 2.0.21; ARCore 1.58.0.
- Android Gradle Plugin 8.7.2, Gradle 8.9 dan JDK 17.
- Build workflow GitHub Actions: Ubuntu runner. Gradle versi tetap disiapkan oleh workflow; ZIP tidak menyertakan Gradle Wrapper.

## P0 — Build
1. Ekstrak ZIP ini. Folder `RoomSenseAR-Android-v3` adalah root proyek; pastikan `.github`, `app`, dan file Gradle berada di root repository Android yang Anda pilih (jangan mencampur GeoAR).
2. Dari GitHub Actions, aktifkan workflow **Build Android APK (RoomSense AR v3)**, lalu **Run workflow**.
3. Workflow menjalankan `testDebugUnitTest`, `lintDebug`, dan `assembleDebug`. Artifact debug dapat diunduh setelah build sukses.
4. Signed release bersifat opsional dan hanya dapat dipilih melalui Run workflow dengan signed_release aktif. Push otomatis dan Run workflow default hanya membangun debug. Konfigurasi signing yang telah dimiliki pengguna dapat diberikan melalui GitHub Actions Secrets. Gunakan nama secret yang sudah tertera di workflow. Jangan kirim material atau nilai signing melalui chat, commit, Git, atau log. Jika tidak ada konfigurasi, hanya debug yang dihasilkan; konfigurasi sebagian menyebabkan job release gagal. Workflow menggunakan penyimpanan sementara di runner, membersihkannya setelah proses release, dan mengunggah release hanya setelah `apksigner verify` sukses. Tidak ada kredensial dalam paket ini.
5. Build debug lokal opsional bila JDK 17, Android SDK 35, dan Gradle 8.9 sudah tersedia: `gradle --no-daemon testDebugUnitTest lintDebug assembleDebug`. Gunakan pengelolaan signing yang aman sesuai kebijakan Anda; jangan masukkan material signing ke repository.

## P1 — Cara pemindaian
1. Izinkan kamera dan, untuk mode Suara, izin mikrofon. Mode jaringan tidak meminta izin mikrofon.
2. Tunggu status AR tracking aktif. Atur mode dan nama sesi, kemudian mulai scan.
3. Bergerak perlahan. Sampel valid yang baru akan diambil setiap perpindahan minimum 0,4 m (sampel pertama diambil saat pembacaan valid tersedia). Bola berwarna radius 7,5 cm ditempatkan pada **posisi fisik ponsel saat sampel direkam**; setelah bergerak, lihat kembali ke posisi sebelumnya.
4. Marker memakai objek ARCore Anchor dan pose tracking terkini. Maksimum 120 marker terbaru dirender/ditahan sebagai anchor; sampel sebelumnya tetap berada di sesi. Reset marker tidak menghapus riwayat.
5. Empat mode: Suara (dBFS atau estimasi dB SPL), Internet (TCP connect ke 1.1.1.1:443), Lokal (TCP ke satu alamat/port yang diatur pengguna), Wi-Fi (RSSI dBm jaringan aktif). Untuk pengukuran lokal, gunakan perangkat milik Anda dengan layanan TCP aktif. Latensi TCP bukan ICMP ping dan tidak mengukur kuat sinyal Wi-Fi; mode Internet dapat memakai jaringan seluler.
6. Suara: catat dBFS dan pembacaan meter referensi pada posisi/waktu dan kondisi yang sama; pada Pengaturan hitung/simpan offset. dB SPL yang dihasilkan hanyalah estimasi karena respons mikrofon, gain, dan perangkat. Tidak ada A-weighting atau sertifikasi SPL. Tidak menyimpan rekaman PCM, hanya pembacaan numerik.
7. Hentikan scan sebelum mengganti mode/target. Membuka aplikasi lain atau aktivitas masuk background akan mengakhiri scan dan menghentikan monitor. Jika tracking hilang sementara, tidak ada sampel sampai tracking kembali. Jika perangkat tidak mendukung ARCore, kamera dan scan spasial tidak tersedia; riwayat tetap bisa diakses.

## P2 — Sesi, riwayat, ekspor
- Satu sesi = satu mode, satu ID unik, satu frame koordinat lokal ARCore. Sesi baru tidak mencampur sampel sesi lama.
- Semua timestamp disimpan dalam ISO-8601 UTC. Posisi XYZ dalam meter (bukan GPS); posisi ekspor adalah snapshot saat pengukuran. Akurasi posisi dapat dipengaruhi drift tracking.
- Riwayat disimpan privat di perangkat dengan AtomicFile, IO serial, dan snapshot terbaru. Penyimpanan asinkron: jika proses mati mendadak, sampel yang belum tersimpan dapat hilang. Sesi yang terputus ditandai selesai saat aplikasi dimulai lagi. Jangan mengandalkan riwayat sebagai backup: ekspor data penting. Backup Android dinonaktifkan untuk privasi.
- Riwayat dapat difilter berdasar mode dan dipilih per sesi; buka detail untuk ekspor CSV/JSON atau hapus dengan konfirmasi. Format JSON v1 sekarang berisi metadata sesi dan array samples, berbeda dari array mentah versi awal. CSV juga memuat ID, frame ID, unit, sumber, timestamp pengukuran dan offset jika tersedia.
- Ekspor memakai FileProvider semula dan file unik di direktori cache, tanpa izin storage tambahan. Kolom teks CSV di-escape. Kolom teks berisiko formula spreadsheet diberi awalan apostrof.
- Marker hanya tersedia dalam frame AR aktif; sesi historis dapat dianalisis atau diekspor, tetapi anchor tidak dapat dipulihkan ke ruangan setelah aplikasi ditutup. Depth testing antarmarker tersedia; occlusion oleh benda nyata belum diterapkan.

## Status validasi dan pengujian
Sumber telah direvisi dan diperiksa secara statis. Lingkungan revisi tidak memiliki Android SDK, Gradle, Kotlin compiler, atau perangkat ARCore; kompilasi, lint Android, unit test JUnit, dan uji perangkat belum dijalankan. Tidak ada APK yang diklaim sudah dibuat. Workflow menjalankan unit test dan lint sebelum build.
Lihat `TEST_PLAN.md` untuk verifikasi perangkat dan build selanjutnya.
