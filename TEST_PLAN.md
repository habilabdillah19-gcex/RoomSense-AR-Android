# RoomSense AR v3 P0–P2 — rencana acceptance test

## CI (belum dijalankan)
- [ ] Gradle 8.9/JDK 17/API 35 resolve dependency.
- [ ] 8 metode JUnit lulus (RMS, calibration offset, freshness, thresholds, distance, target validation, CSV/JSON/isolasi sesi).
- [ ] lintDebug lulus, debug APK muncul dan dapat dipasang.
- [ ] Tanpa signing: debug artifact saja; release tidak diunggah.
- [ ] Konfigurasi signing tidak lengkap: release step gagal tanpa mengungkap nilai rahasia.
- [ ] Dengan konfigurasi signing milik pengguna yang valid: apksigner verify berhasil dan artifact signed release muncul.

## Perangkat fisik (belum dijalankan)
1. API 26–29 dan API 35: jalankan aplikasi; periksa layout dan rotasi; pastikan tidak crash.
2. Tolak izin kamera: tampilkan ajakan izin, bukan crash. Izinkan kamera; uji ARCore belum terpasang/tidak didukung.
3. Mode jaringan tanpa izin mikrofon: mode tetap bisa dimulai. Mode suara: izin mikrofon diminta saat mulai.
4. Tracking: pindah sekitar 0,4 m, kembali lihat posisi terakhir; marker 3D tetap pada titik saat kamera bergerak. Tracking hilang: tidak ada titik baru.
5. Suara: pembacaan awal kosong/dBFS; bandingkan dengan alat referensi; simpan offset, mulai sesi baru, periksa unit estimasi. Coba cabut izin; error terlihat.
6. Internet TCP: pastikan nilai ms; matikan data/Wi-Fi dan cek error/timeout yang dibedakan dari nilai valid.
7. Lokal TCP: masukkan satu IP dan port layanan aktif; cek target salah/port tertutup/dns gagal.
8. Wi-Fi: cek RSSI dBm saat Wi-Fi terhubung; matikan Wi-Fi, pastikan status 'tidak tersedia'.
9. Lifecycle: masuk background saat scan; pastikan scan berakhir, sensor berhenti, dan resume dapat mulai sesi baru.
10. Simpan 2 sesi dengan mode/nama berbeda; ekspor masing-masing. CSV/JSON hanya berisi sampel sesi pilihan. Periksa nilai negatif, koma, tanda kutip, UTC, ID unik dan koordinat.
11. Restart aplikasi; riwayat masih tersedia. Bersihkan marker tanpa menghapus sesi. Hapus sesi hanya setelah konfirmasi.
12. Scan panjang: marker dibatasi 120, data lama masih diekspor. Periksa panas, stabilitas, baterai.

## P3 — Spatial Heatmap 3D (v3.1.0)
- [ ] Unit test midpoint IDW, batas gap/indeks, dukungan 3D, batas keluaran, skala warna kontinu, dan ekstrem pengukuran.
- [ ] Alihkan Point cloud ↔ Heatmap 3D saat scan berlangsung; jumlah sampel tidak reset.
- [ ] Pindahkan ponsel 0,4–0,8 m di depan permukaan bertekstur; lihat kembali. Bola nyata dan gradasi melekat ke koordinat dunia, bukan layar.
- [ ] Mulai dari satu titik: hanya titik nyata, tidak ada sel estimasi. Lalu ambil titik berdekatan dan periksa estimasi muncul; lompati jarak >1,10 m dan pastikan celah tidak diisi estimasi.
- [ ] Uji perubahan ketinggian; sel estimasi mengikuti XYZ dan bukan proyeksi datar.
- [ ] Ubah opasitas, diameter, dan toggle pusat sampel tanpa memulai sesi baru.
- [ ] Uji keempat mode; dBm Wi-Fi semakin negatif semakin merah, suara/latensi semakin tinggi semakin merah; legenda menggunakan unit sesi aktif.
- [ ] Kehilangan tracking, clear marker, dan scan baru harus membuang field lama; setelah stop, heatmap sesi terakhir dapat dilihat selama frame AR masih aktif.
- [ ] Ekspor CSV/JSON: nomor dan jumlah data sesuai sampel nyata, sel interpolasi tidak tercampur.
- [ ] Uji scan panjang dan FPS/termal; anchor dan sel estimasi tidak melampaui 120 dan 480.

## P4 — v3.2.0
- [ ] Tiga unit test statistik: nilai negatif, pemisahan unit dan invalid, sesi kosong.
- [ ] Tema Sistem/Terang/Gelap tetap konsisten setelah restart, dengan kontras panel dan dialog.
- [ ] Toggle fokus selama scan tanpa menghentikannya; keluar fokus memulihkan kontrol lengkap.
- [ ] Layar kecil/landscape: HUD atas dapat digulir, tombol stop tetap terlihat.
- [ ] Cari riwayat melalui nama/tanggal, kombinasikan filter mode; verifikasi statistik menggunakan titik valid sesi tersebut.
- [ ] Pose stabil: IDW tidak dihitung berulang; pergeseran anchor >3 cm, anchor hilang, sesi baru, dan clear marker memperbarui field. Uji rotasi/konteks EGL baru.

## P5 — v3.3.0
- [ ] Unit test proyeksi, aspek skala, posisi kosong/sama, filter, hit test, batas renderer, gap jalur, ekstrem dan panduan AR.
- [ ] Selesaikan scan 3+ titik, buka Tinjauan spasial, ganti atas/samping, sentuh titik dan cocokkan XYZ/angka dengan ekspor CSV.
- [ ] Zoom/pan/reset, pilih titik sebelumnya/berikutnya dan ekstrem. Uji layar pendek, orientasi, tema terang/gelap, aksesibilitas tanpa sentuhan pada peta.
- [ ] Tutup aplikasi, buka lagi, tolak izin kamera: riwayat dan tinjauan tetap bisa dibuka. Coba sesi panjang >1.500 titik; pilih titik yang sebelumnya tidak divisualisasikan melalui navigasi.
- [ ] Uji tracking gagal (cahaya redup, ponsel digerakkan terlalu cepat, dinding polos) dan percobaan ulang AR ketika scan berhenti; tidak ada sampel baru ketika tracking hilang.

## P6 — v3.4.0
- [ ] Unit test single export/backup round-trip, deduplikasi yang mengabaikan waktu monotonik, konflik, versi/koordinat/timestamp/unit/ID/index/UTF-8 tidak valid, batas ukuran dan kedalaman JSON.
- [ ] Buat dua sesi lengkap; backup semua ke Documents. Verifikasi file JSON dan titik.
- [ ] Impor backup yang sama: 0 ditambahkan, 2 duplikat. Ubah nilai pada salinan dengan ID sama: konflik terdeteksi, data lama tidak berubah.
- [ ] Impor JSON satu sesi dari v3.3.0, lalu buka Tinjauan spasial dan ekspor ulang; bandingkan jumlah dan XYZ/nilai.
- [ ] Uji file rusak, file terlalu besar, pembatalan picker, provider gagal/tidak tersedia, disk penuh; jangan menambah atau menimpa sesi setelah kegagalan.
- [ ] Uji pergantian orientasi selama backup/impor. Import hanya selesai setelah penyimpanan atomik berhasil; relaunch dan periksa riwayat.
- [ ] Uji migration antar-APK Debug: ekspor/backup di lokasi luar aplikasi, uninstall, instal v3.4.0, impor hasil backup, periksa seluruh data; jangan uninstall sebelum file terverifikasi.
- [ ] Mode riwayat dan pemulihan tetap dapat digunakan tanpa izin kamera atau mikrofon; tidak ada izin baru.


## P7 — AR Optional + pengukuran manual pada perangkat non-ARCore

1. Instal debug APK pada Xiaomi Pad 7. Jika unsupported, buka aplikasi tanpa dialog instalasi Google Play Services for AR dan tanpa izin kamera. Pastikan Manual 2D terpilih serta AR 3D tidak dapat dipilih.
2. Sambungkan Wi-Fi, pilih RSSI, mulai scan, isi X/Z dalam meter dari titik asal, simpan pembacaan valid. Ulangi di posisi lain; cek titik berwarna dan nilai. Percobaan menekan berulang tanpa pembacaan baru tidak menambahkan titik.
3. Uji AudioRecord (izinkan mikrofon), TCP lokal/internet; cek kegagalan/timeout tidak tercatat sebagai nilai valid. Akhiri scan dan buka riwayat, statistik, tinjauan X/Z serta ekspor JSON/CSV.
4. Backup sesi manual dan ARCore, impor dalam v3.5.0, cek sumber koordinat benar, Y manual = 0, duplikat tidak ditimpa. Coba JSON v3.4.0 dan pastikan tetap dapat diimpor.
5. Uji perangkat ARCore yang didukung: AR 3D masih berjalan, pindah ke Manual 2D saat tidak scanning, kembali ke AR 3D; hindari pergantian mode saat scan sedang berlangsung.
6. Uji rotate tablet, background/resume, penolakan izin mikrofon, kegagalan pemeriksaan dukungan AR, dan pemulihan sesi selesai.

## P8 — Android v3.6.0 dan iOS v1.0.0

### Perbandingan sesi (Android dan iOS)
- [ ] Buat dua sesi Wi-Fi/latensi pada rute yang sama, buka detail salah satunya, pilih **Bandingkan dengan sesi lain**. Cocokkan rata-rata dan titik terburuk dengan detail tiap sesi. Urutan Sebelum/Sesudah harus mengikuti waktu, bukan urutan pilihan.
- [ ] Tombol nonaktif bila tidak ada sesi lain dengan mode dan unit yang sama (misalnya dBFS vs dB SPL).

### Lintas platform
- [ ] Backup dari Android, impor di iPhone; backup dari iPhone, impor di Android. Bandingkan jumlah titik, nilai dan XYZ. Impor ulang: semua duplikat.

### iPhone/iPad fisik (simulator tidak memiliki ARKit)
- [ ] Tolak lalu izinkan kamera dan mikrofon; Manual 2D tetap berjalan tanpa kamera.
- [ ] AR 3D: titik muncul tiap 0,4 m dan tetap di tempatnya saat dilihat kembali; heatmap muncul di antara titik berdekatan.
- [ ] Suara: nilai berubah saat tepuk tangan; sambungkan/lepas headset saat scan; terima panggilan saat scan (scan berakhir).
- [ ] Latensi lokal: izin Jaringan Lokal muncul; port tertutup menampilkan Gagal, bukan nilai.
- [ ] Kunci layar atau pindah aplikasi saat scan: sesi berakhir dan tersimpan.
- [ ] Putar layar dan coba iPad; tombol Akhiri scan selalu terlihat.

## P9 — Android v3.7.0 dan iOS v1.1.0: Manual 2D

- [ ] Isi ukuran ruangan, mulai scan, sentuh peta di beberapa tempat dan simpan. Tanda silang mengikuti sentuhan; X/Z cocok dengan jarak sebenarnya (±10 cm dari titik yang disentuh).
- [ ] Peta masih dapat digulir dengan jari yang dimulai di luar atau di atas peta; menggulir tidak memindahkan tanda silang.
- [ ] Estimasi muncul setelah dua posisi, tidak mengisi area jauh, dan hilang saat sakelar dimatikan.
- [ ] Ketik posisi di luar ruangan: peta melebar dan garis ruangan tetap.
- [ ] Xiaomi Pad 7: ulangi dalam orientasi tegak dan mendatar.
