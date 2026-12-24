## v3.7.0 Android dan v1.1.0 iOS — P9 Manual 2D dengan sentuhan

- Isi ukuran ruangan (lebar X dan panjang Z, 1–100 m) sebelum scan. Titik asal (0,0) adalah satu sudut ruangan. Ukuran ini hanya membantu menggambar peta dan tidak ikut diekspor.
- Saat scan, **sentuh peta** di tempat Anda berdiri, lalu simpan titik. Posisi dibulatkan ke 10 cm. Kolom X/Z tetap dapat diketik.
- **Estimasi area**: IDW pada bidang X/Z, muncul setelah ada dua posisi berbeda. Area yang lebih dari 1,25 m dari titik terdekat dibiarkan kosong. Dapat dimatikan, dan tersedia juga di tinjauan spasial sesi manual.
- Estimasi tidak memperhitungkan dinding atau propagasi sinyal. Ekspor dan format JSON v1 tidak berubah dan hanya memuat titik asli.

## v3.6.0 Android dan v1.0.0 iOS — P8 lintas platform

- **Bandingkan sesi** (Android dan iOS): dari detail sesi di riwayat, pilih sesi lain dengan mode dan unit yang sama, misalnya sebelum dan sesudah router dipindah. Menampilkan selisih rata-rata, titik terburuk, serta porsi titik baik/sedang/buruk. Sesi yang lebih lama selalu menjadi "Sebelum".
- Hanya sebaran nilai yang dibandingkan. Titik asal tiap sesi berbeda, jadi posisi titik tidak dicocokkan. Selisih di bawah 3 dB atau 5 ms ditampilkan sebagai "hampir sama"; ini aturan tampilan, bukan uji statistik.
- **RoomSense untuk iPhone/iPad** ada di folder [`ios/`](ios/README.md): AR 3D dengan ARKit, Manual 2D, suara, dan latensi TCP. iOS tidak menyediakan RSSI Wi-Fi untuk aplikasi biasa, jadi mode itu hanya dapat dilihat dari sesi yang diimpor.
- Backup JSON v1 dapat dipindah dua arah antara Android 3.6.0+ dan iOS. Sesi ARKit memakai awalan frame `arkit:` dan `coordinate_system` sendiri; Android sebelum 3.6.0 menolak file yang memuat sesi tersebut.
- File contoh di `shared/` dibaca oleh unit test kedua aplikasi. Perubahan format wajib memperbarui kedua sisi.

## v3.5.0 — kompatibilitas perangkat tanpa ARCore

RoomSense memeriksa dukungan ARCore terlebih dahulu (AR Optional). Perangkat yang tidak didukung atau belum terverifikasi, termasuk Xiaomi Pad 7 yang menunjukkan pesan inkompatibilitas Play Services for AR, dapat memilih **Manual 2D** tanpa memasang layanan AR atau memberi izin kamera. AR 3D tetap tersedia hanya pada perangkat yang didukung.

- Pilih mode Wi-Fi RSSI, suara, latensi TCP internet/lokal; mulai scan, ukur jarak X/Z terhadap titik asal ruangan, tunggu pembacaan baru, lalu simpan titik.
- Peta 2D menampilkan titik sensor asli berwarna berdasarkan nilai; tidak melacak posisi, tidak membuat heatmap 3D atau denah otomatis. Y=0 adalah placeholder bidang 2D, bukan tinggi terukur.
- Riwayat, tinjauan X/Z, statistik, ekspor CSV/JSON, dan backup/import tetap tersedia. CSV mendapat kolom `coordinate_system`; JSON v1 membedakan frame ARCore lama dan frame `manual:`. Backup manual dapat dipulihkan mulai v3.5.0; versi sebelumnya tidak menerima sistem koordinat manual.
- Jangan memaksa pemasangan ARCore di perangkat yang tidak tersertifikasi. Verifikasi perangkat fisik diperlukan.

# RoomSense AR v3.4.0 — P0–P6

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
Baseline v3.0.3 berhasil dikompilasi dan dibangun melalui GitHub Actions #3 (compile, test, lint, assemble). Revisi v3.1.0 memerlukan verifikasi CI baru; pengujian perangkat fisik belum dilakukan. Workflow menjalankan unit test dan lint sebelum mengunggah APK.
Lihat `TEST_PLAN.md` untuk verifikasi perangkat dan build selanjutnya.

## v3.1.0 — P3 Spatial Heatmap 3D

- Pilih **Point cloud** (pusat titik nyata) atau **Heatmap 3D** (splat radial transparan pada sel XYZ dengan warna kontinu). Ubah tampilan tanpa menghentikan scan.
- Interpolasi inverse-distance weighting (IDW) pada grid 0,20 m, hanya dalam radius dukungan sekitar 0,22 m dari segmen dua sampel berurutan yang masih tracking. Segmen dengan jarak >1,10 m atau indeks hilang tidak menghasilkan estimasi. Radius pencarian tetangga 1,10 m; maksimal enam tetangga.
- Hingga 120 anchor terukur dan 480 sel estimasi terbaru. Worker terpisah menghitung ulang snapshot pose sekitar setiap 500 ms; hasil lama dibuang jika sumber anchor hilang atau sesi berganti.
- UI membedakan jumlah titik terukur vs sel estimasi, menunjukkan legenda metrik dan ekstrem **terukur** (level suara/latensi tertinggi atau RSSI terlemah).
- Pengaturan visual: opasitas 15–100%, diameter marker 8–32 cm, dan pilihan menampilkan pusat sampel nyata pada heatmap. Pengaturan tersimpan di perangkat; data pengukuran tidak berubah.
- Ekspor masih hanya berisi sampel nyata. Tidak ada rekonstruksi ruangan, pemetaan dinding, occlusion benda nyata, model akustik/RF, atau persistensi anchor lintas proses. IDW dB merupakan interpolasi numerik, bukan prediksi energi/propagasi. Warna memakai skala visual tetap, bukan ambang keselamatan.
- APK v3.1.0 memerlukan pengujian perangkat fisik; v3.0.3 sebelumnya lulus compile, unit test, lint dan build debug pada GitHub Actions #3.
- Debug APK dari runner yang berbeda dapat memiliki sertifikat debug berbeda. Ekspor sesi dahulu jika Android meminta uninstall versi sebelumnya. Tidak ada perubahan material release signing.

## v3.2.0 — P4 UX, laporan, dan performa
- Tema Sistem/Terang/Gelap pada pengaturan sesi, disimpan lokal. Panel HUD adaptif pada kamera; mode fokus menyisakan ringkasan dan tombol mulai/akhiri scan.
- HUD atas dapat digulir pada layar pendek. Riwayat dan pengaturan tetap dapat dibuka setelah keluar dari mode fokus.
- Riwayat: cari nama/tanggal, filter mode, waktu lokal untuk tampilan (UTC tetap disimpan/diekspor). Detail sesi menampilkan min/rata-rata aritmetika/maks per unit, hanya sampel valid; nilai dB bukan rata-rata energi/Leq.
- Renderer menyimpan binding GLSL per konteks dan menghitung ulang field IDW bila input berubah (perpindahan pose sumber di atas 3 cm atau data berubah), tetap membatasi frekuensi 500 ms.
- Tidak mengubah format ekspor, sensor, izin, batas anchor, atau prosedur release signing. Validasi perangkat fisik ARCore masih diperlukan sebelum distribusi produksi.

## v3.3.0 — P5 Spatial Session Review
- Buka **Tinjauan spasial** dari sesi selesai atau riwayat. Tidak membutuhkan pelacakan AR aktif; memakai sampel asli yang sudah tersimpan.
- Proyeksi atas X/Z dan samping X/Y (satuan meter, sumbu positif ditandai); grid mempertahankan rasio kedua sumbu. Sentuh titik, geser peta, zoom 1–4×, reset, atau navigasikan semua sampel lewat tombol Sebelumnya/Berikutnya.
- Warna konsisten dengan legenda heatmap; pilih titik ekstrem sesuai mode. Detail nilai, indeks, tiga koordinat dan waktu UTC. Unit berbeda tidak dicampur.
- Garis hanya menghubungkan indeks berurutan dengan jarak 3D maksimal 1,1 m; tidak menyimpulkan jalur kontinu melintasi celah. Tampilkan maksimal 1.500 titik secara eksplisit bila sesi panjang; titik awal/akhir, terpilih dan ekstrem dipertahankan. Data asli dan ekspor tetap lengkap.
- Tinjauan ini bukan floor plan, GPS, peta ruangan hasil rekonstruksi, atau pemulihan anchor ke dunia fisik. Tidak ada interpolasi baru.
- Status tracking AR lebih jelas dalam bahasa Indonesia, dengan panduan pencahayaan, gerakan, tekstur permukaan, dukungan ARCore, serta percobaan ulang kamera setelah scan dihentikan. Pengaturan tema turut menyesuaikan ikon system bar.

## v3.4.0 — P6 Portable Session Backup & Restore

- Pada **Riwayat sesi → Backup & pemulihan**, pilih **Backup semua sesi** untuk membuat file JSON melalui pemilih dokumen Android. Pilih lokasi di luar penyimpanan privat aplikasi (misalnya folder Documents atau penyimpanan yang pengguna pilih).
- **Impor JSON** menerima JSON satu sesi keluaran RoomSense v3 sebelumnya dan JSON backup beberapa sesi skema v1. Tidak memerlukan izin penyimpanan luas, kamera, mikrofon, atau koneksi jaringan; provider dokumen yang dipilih pengguna mungkin memerlukan koneksinya sendiri.
- Impor hanya ketika tidak ada scan; data disaring dan divalidasi sebelum disimpan secara atomik. Semua sesi baru dari file valid digabung tanpa menghapus riwayat sebelumnya. ID sama dan data sama = duplikat dilewati; ID sama dan data berbeda = konflik dilewati. Sesi impor tidak menjadi sesi AR aktif atau mengembalikan anchor fisik.
- Pemulihan dibatasi file UTF-8 ≤16 MiB, maksimal 1.000 sesi dan 30.000 sampel per file. Backup yang terlalu besar gagal dengan pesan yang jelas; ekspor JSON sesi secara terpisah (batas impor per file tetap berlaku). CSV hanya untuk analisis, tidak dapat diimpor. Tidak ada pemulihan otomatis dari aplikasi yang sudah di-uninstall.
- Sebelum mengganti APK Debug dengan sertifikat berbeda: dari versi lama ≥3.4.0 buat backup semua sesi, atau dari versi 3.3.0 dan sebelumnya simpan JSON setiap sesi. Pastikan file ada di luar direktori privat aplikasi sebelum uninstall; setelah instalasi versi baru, impor JSON tersebut dari riwayat. Pengujian SAF dan migrasi perangkat fisik tetap diperlukan.
