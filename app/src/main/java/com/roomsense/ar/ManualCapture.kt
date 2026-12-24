package com.roomsense.ar

import java.util.UUID
import kotlin.math.abs

/** Keep measured AR poses distinct from explicitly user-entered floor coordinates. */
enum class CoordinateSource(val jsonLabel: String, val title: String) {
    ARCORE("ARCore local Cartesian; metres; Y-up; not GPS", "ARCore · posisi otomatis"),
    /** Recorded by RoomSense for iOS. Android can review and export these sessions, never record them. */
    ARKIT("ARKit local Cartesian; metres; Y-up; not GPS", "ARKit (iPhone/iPad) · posisi otomatis"),
    MANUAL("Manual local floor X/Z; metres; Y=0 placeholder; not GPS", "Manual 2D · posisi input pengguna");

    companion object {
        private const val MANUAL_PREFIX = "manual:"
        private const val ARKIT_PREFIX = "arkit:"
        fun fromFrameId(frameId: String) = when {
            frameId.startsWith(MANUAL_PREFIX) -> MANUAL
            frameId.startsWith(ARKIT_PREFIX) -> ARKIT
            else -> ARCORE
        }
        fun newManualFrameId() = MANUAL_PREFIX + UUID.randomUUID().toString()
    }
}

/** Floor plane in a user-defined origin, not an AR, GPS, or automatic odometry measurement. */
data class ManualPosition(val x: Float, val z: Float) {
    init {
        require(isValid(x, z)) { "X dan Z harus berupa angka hingga ±1.000 m." }
    }

    companion object {
        fun isValid(x: Float, z: Float) =
            x.isFinite() && z.isFinite() && abs(x) <= 1000f && abs(z) <= 1000f

        fun parse(x: String, z: String): ManualPosition? = runCatching {
            ManualPosition(x.trim().replace(',', '.').toFloat(), z.trim().replace(',', '.').toFloat())
        }.getOrNull()
    }
}

internal object ManualCapture {
    fun capture(session: ScanSession, position: ManualPosition, reading: SensorReading,
                nowMs: Long, capturedAt: String): RoomSample {
        require(session.coordinateSource == CoordinateSource.MANUAL && session.endedAt == null) {
            "Mulai sesi manual yang aktif terlebih dahulu."
        }
        val maxAge = if (session.mode == ScanMode.SOUND) 1200L else 2500L
        require(reading.isFresh(nowMs, maxAge) && reading.elapsedMs >= session.startedElapsedMs) {
            "Tunggu pembacaan sensor terbaru di titik ini."
        }
        val units = when (session.mode) {
            ScanMode.SOUND -> setOf("dBFS", "dB SPL (est.)", "dB SPL")
            ScanMode.WIFI_RSSI -> setOf("dBm")
            ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> setOf("ms")
        }
        require(reading.unit in units) { "Unit pembacaan tidak sesuai dengan sesi." }
        require(reading.elapsedMs > (session.samples.lastOrNull()?.reading?.elapsedMs ?: -1L)) {
            "Tunggu pembacaan baru sebelum menyimpan titik berikutnya."
        }
        return RoomSample(sessionId = session.id, index = session.samples.size + 1,
            timestampIso = capturedAt, mode = session.mode, reading = reading,
            x = position.x, y = 0f, z = position.z)
    }
}
