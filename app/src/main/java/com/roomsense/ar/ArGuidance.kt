package com.roomsense.ar

/** Localized ARCore status messages: never expose opaque exception strings as instructions. */
internal fun trackingStatus(reason: String, frameId: String): ArStatus {
    val (message, guidance) = when (reason) {
        "INSUFFICIENT_LIGHT" -> "Cahaya kurang" to "Pindah ke area yang cukup terang agar kamera dapat melacak fitur."
        "EXCESSIVE_MOTION" -> "Gerakan terlalu cepat" to "Gerakkan ponsel lebih perlahan dan tunggu posisi stabil."
        "INSUFFICIENT_FEATURES" -> "Fitur visual kurang" to "Arahkan kamera ke permukaan bertekstur, bukan dinding polos atau cermin."
        "CAMERA_UNAVAILABLE" -> "Kamera tidak tersedia" to "Tutup aplikasi lain yang menggunakan kamera, lalu coba lagi."
        "BAD_STATE" -> "Tracking belum stabil" to "Tunggu beberapa saat; bila perlu akhiri scan dan coba ulang kamera."
        else -> "Mencari tracking AR…" to "Arahkan kamera ke permukaan bertekstur dan gerakkan perlahan."
    }
    return ArStatus(message, frameId, guidance = guidance, canRetry = reason in setOf("CAMERA_UNAVAILABLE", "BAD_STATE"))
}

internal fun arSetupFailure(exceptionName: String): ArStatus = when (exceptionName) {
    "UnavailableDeviceNotCompatibleException" -> ArStatus("Perangkat belum mendukung ARCore",
        guidance = "Gunakan mode manual 2D untuk pengukuran, riwayat dan tinjauan tanpa kamera AR.", unsupported = true)
    "UnavailableArcoreNotInstalledException", "UnavailableApkTooOldException", "UnavailableUserDeclinedInstallationException" ->
        ArStatus("Layanan AR belum siap", guidance = "Instal atau perbarui Google Play Services for AR, kemudian coba ulang kamera.", canRetry = true)
    "UnavailableSdkTooOldException" -> ArStatus("Versi RoomSense perlu diperbarui", guidance = "Perbarui aplikasi sebelum menggunakan AR.")
    "CameraNotAvailableException" -> ArStatus("Kamera tidak tersedia", guidance = "Tutup aplikasi lain yang memakai kamera, lalu coba ulang.", canRetry = true)
    "SecurityException" -> ArStatus("Akses kamera ditolak", guidance = "Periksa izin kamera pada pengaturan Android.", canRetry = true)
    else -> ArStatus("AR tidak tersedia", guidance = "Coba ulang kamera. Riwayat dan tinjauan sesi tetap bisa dibuka.", canRetry = true)
}
