package com.roomsense.ar

import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.log10
import kotlin.math.sqrt

enum class ScanMode(val label: String, val shortLabel: String) {
    SOUND("Suara", "Suara"),
    TCP_PUBLIC("Latensi internet (TCP)", "Internet"),
    TCP_LOCAL("Latensi target lokal (TCP)", "Lokal"),
    WIFI_RSSI("Kekuatan sinyal Wi-Fi", "Wi-Fi")
}

enum class ReadingStatus { WAITING, VALID, TIMEOUT, UNAVAILABLE, ERROR }

data class SensorReading(
    val status: ReadingStatus = ReadingStatus.WAITING,
    val value: Double? = null,
    val unit: String = "",
    val source: String = "",
    val timestampIso: String = "",
    val elapsedMs: Long = 0,
    val rawDbfs: Double? = null,
    val calibrationOffsetDb: Double? = null,
    val detail: String = ""
) {
    fun isFresh(nowMs: Long, maxAgeMs: Long = 2500): Boolean =
        status == ReadingStatus.VALID && value?.isFinite() == true &&
            (nowMs - elapsedMs) in 0..maxAgeMs

    fun displayText(): String = when (status) {
        ReadingStatus.VALID -> value?.let { String.format(Locale.US, "%.1f %s", it, unit) } ?: "—"
        ReadingStatus.WAITING -> "Menunggu"
        ReadingStatus.TIMEOUT -> "Timeout"
        ReadingStatus.UNAVAILABLE -> "Tidak tersedia"
        ReadingStatus.ERROR -> "Gagal"
    }
}

data class TcpTarget(val host: String, val port: Int) {
    init {
        // An explicit single host, not a URL, range, path, or shell command.
        require(host.length in 1..253 && host.matches(Regex("[A-Za-z0-9][A-Za-z0-9.:-]*"))) {
            "Masukkan hostname atau alamat IP yang valid."
        }
        require(port in 1..65535) { "Port harus 1–65535." }
    }
    override fun toString(): String = if (':' in host) "[$host]:$port" else "$host:$port"
}

data class RoomSample(
    val id: String = UUID.randomUUID().toString(),
    val sessionId: String,
    val index: Int,
    val timestampIso: String,
    val mode: ScanMode,
    val reading: SensorReading,
    val x: Float,
    val y: Float,
    val z: Float
)

data class ScanSession(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val frameId: String,
    val mode: ScanMode,
    val startedAt: String = Instant.now().toString(),
    // Monotonic start is relevant only to the live process, not imported history.
    val startedElapsedMs: Long = 0,
    val endedAt: String? = null,
    val samples: List<RoomSample> = emptyList()
) {
    val coordinateSource: CoordinateSource get() = CoordinateSource.fromFrameId(frameId)
}

data class ArStatus(
    val message: String,
    val frameId: String? = null,
    val tracking: Boolean = false,
    val guidance: String? = null,
    val canRetry: Boolean = false,
    val unsupported: Boolean = false
)
data class ScanRequest(val sessionId: String, val mode: ScanMode, val startedElapsedMs: Long, val reading: SensorReading)

object MeasurementMath {
    fun dbfs(sumSquares: Double, count: Int): Double {
        require(sumSquares >= 0.0 && sumSquares.isFinite() && count > 0)
        return 20.0 * log10(sqrt(sumSquares / count).coerceAtLeast(1e-6))
    }

    fun calibratedDb(dbfs: Double, offset: Double?): Double = dbfs + (offset ?: 0.0)

    fun color(mode: ScanMode, reading: SensorReading): Long {
        val value = reading.value ?: return 0xFF94A3B8
        val score = when (mode) {
            ScanMode.SOUND -> if (reading.unit == "dBFS") when {
                value < -45 -> 0; value < -20 -> 1; else -> 2
            } else when {
                value < 45 -> 0; value <= 65 -> 1; else -> 2
            }
            ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> when {
                value < 30 -> 0; value <= 100 -> 1; else -> 2
            }
            ScanMode.WIFI_RSSI -> when {
                value >= -60 -> 0; value >= -75 -> 1; else -> 2
            }
        }
        return when (score) { 0 -> 0xFF10B981; 1 -> 0xFFF59E0B; else -> 0xFFEF4444 }
    }

    fun shouldSample(previous: FloatArray?, current: FloatArray, distance: Float = 0.4f): Boolean {
        if (current.size != 3 || current.any { !it.isFinite() }) return false
        if (previous == null) return true
        val dx = current[0] - previous[0]
        val dy = current[1] - previous[1]
        val dz = current[2] - previous[2]
        return dx * dx + dy * dy + dz * dz >= distance * distance
    }
}
