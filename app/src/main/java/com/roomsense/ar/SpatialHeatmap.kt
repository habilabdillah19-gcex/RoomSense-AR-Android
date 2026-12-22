package com.roomsense.ar

import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class VisualizationMode(val label: String) {
    POINT_CLOUD("Point cloud"), HEATMAP("Heatmap 3D")
}

data class VisualizationOptions(
    val mode: VisualizationMode = VisualizationMode.HEATMAP,
    val opacity: Float = 0.65f,
    val radiusM: Float = 0.075f,
    val showMeasured: Boolean = true
) {
    val safeOpacity: Float get() = opacity.coerceIn(0.15f, 1f)
    val safeRadius: Float get() = radiusM.coerceIn(0.04f, 0.16f)
}

data class HeatmapStats(
    val mode: ScanMode? = null,
    val unit: String = "",
    val measured: Int = 0,
    val estimated: Int = 0,
    val extremeMeasured: Double? = null
)

data class Vec3(val x: Float, val y: Float, val z: Float) {
    fun finite(): Boolean = x.isFinite() && y.isFinite() && z.isFinite()
    fun distanceSquared(other: Vec3): Float {
        val dx = x - other.x
        val dy = y - other.y
        val dz = z - other.z
        return dx * dx + dy * dy + dz * dz
    }
    fun lerp(other: Vec3, t: Float) =
        Vec3(x + (other.x - x) * t, y + (other.y - y) * t, z + (other.z - z) * t)
}

data class SpatialValue(val index: Int, val position: Vec3, val value: Double)
data class HeatCell(val position: Vec3, val value: Double, val support: Int)

/**
 * Sparse 3D IDW near consecutive measured segments. This is an estimate of the numeric
 * measurement, not a propagation model, surface scan, or reconstruction of the room.
 *
 * Grid cells are produced only in a narrow tube around consecutive tracked observations.
 * No extrapolation across missing samples, long gaps, or other scan sessions.
 */
object SpatialHeatmap {
    const val MAX_SAMPLES = 120
    const val MAX_CELLS = 480
    const val GRID_M = 0.20f
    const val MAX_GAP_M = 1.10f
    const val TUBE_M = 0.22f
    const val SUPPORT_M = 1.10f
    private const val MIN_GAP_M = 0.20f
    private const val RAW_EXCLUSION_M = 0.11f
    private const val MAX_NEIGHBORS = 6

    private data class Grid(val x: Int, val y: Int, val z: Int) {
        fun position() = Vec3(x * GRID_M, y * GRID_M, z * GRID_M)
    }

    private fun grid(v: Vec3) = Grid(
        (v.x / GRID_M).roundToInt(), (v.y / GRID_M).roundToInt(), (v.z / GRID_M).roundToInt()
    )

    fun build(input: List<SpatialValue>, maxCells: Int = MAX_CELLS): List<HeatCell> {
        val limit = maxCells.coerceIn(0, MAX_CELLS)
        if (limit == 0) return emptyList()
        val samples = input.asSequence().filter { it.position.finite() && it.value.isFinite() }
            .distinctBy { it.index }.sortedBy { it.index }.toList().takeLast(MAX_SAMPLES)
        if (samples.size < 2) return emptyList()
        val output = ArrayList<HeatCell>(limit)
        val attempted = HashSet<Grid>()
        // Recent segments first so the bounded field remains useful on a long scan.
        for (i in samples.lastIndex downTo 1) {
            val a = samples[i - 1]
            val b = samples[i]
            if (b.index != a.index + 1) continue
            val distance = sqrt(a.position.distanceSquared(b.position))
            if (!distance.isFinite() || distance !in MIN_GAP_M..MAX_GAP_M) continue
            val steps = ceil(distance / GRID_M).toInt().coerceAtLeast(2)
            for (step in 0..steps) {
                val center = grid(a.position.lerp(b.position, step.toFloat() / steps))
                for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                    val key = Grid(center.x + dx, center.y + dy, center.z + dz)
                    if (key in attempted) continue
                    val p = key.position()
                    if (!inSegmentTube(p, a.position, b.position)) continue
                    attempted.add(key)
                    // Never replace a measured position with an inferred cell.
                    if (samples.any { it.position.distanceSquared(p) < RAW_EXCLUSION_M * RAW_EXCLUSION_M }) continue
                    // Endpoints support this cell; other nearby measured points contribute
                    // to the smooth numeric estimate. Distinct sample IDs only.
                    val near = samples.map { it to it.position.distanceSquared(p) }
                        .filter { it.second <= SUPPORT_M * SUPPORT_M }
                        .sortedBy { it.second }.take(MAX_NEIGHBORS)
                    if (near.size < 2) continue
                    var weighted = 0.0
                    var weights = 0.0
                    near.forEach { (sample, d2) ->
                        val w = 1.0 / d2.toDouble().coerceAtLeast(0.01)
                        weighted += w * sample.value
                        weights += w
                    }
                    val value = weighted / weights
                    if (!value.isFinite()) continue
                    output.add(HeatCell(p, value, near.size))
                    if (output.size >= limit) return output
                }
            }
        }
        return output
    }

    /** The point projects inside the segment, not before or beyond the observations. */
    internal fun inSegmentTube(p: Vec3, a: Vec3, b: Vec3): Boolean {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val dz = b.z - a.z
        val lengthSq = dx * dx + dy * dy + dz * dz
        if (lengthSq < MIN_GAP_M * MIN_GAP_M || lengthSq > MAX_GAP_M * MAX_GAP_M) return false
        val t = ((p.x - a.x) * dx + (p.y - a.y) * dy + (p.z - a.z) * dz) / lengthSq
        if (t !in 0.02f..0.98f) return false
        return p.distanceSquared(a.lerp(b, t)) <= TUBE_M * TUBE_M
    }
}

data class MetricScale(val favorable: Double, val middle: Double, val unfavorable: Double, val unit: String) {
    fun normalized(value: Double): Float {
        if (!value.isFinite()) return 0f
        // Works for ascending noise/latency and descending signal strength.
        val towardsBad = (value - favorable) / (unfavorable - favorable)
        val pivot = (middle - favorable) / (unfavorable - favorable)
        return (if (towardsBad <= pivot) 0.5 * towardsBad / pivot
            else 0.5 + 0.5 * (towardsBad - pivot) / (1.0 - pivot)).toFloat().coerceIn(0f, 1f)
    }
}

/** A fixed, continuous visualization palette, not a safety or quality certification. */
object HeatmapPalette {
    const val COOL = 0xFF10B981L
    const val MID = 0xFFF59E0BL
    const val HOT = 0xFFEF4444L

    fun scale(mode: ScanMode, unit: String): MetricScale = when (mode) {
        ScanMode.SOUND -> if (unit == "dBFS") MetricScale(-65.0, -32.5, -10.0, "dBFS")
            else MetricScale(30.0, 55.0, 80.0, "dB SPL est.")
        ScanMode.TCP_PUBLIC, ScanMode.TCP_LOCAL -> MetricScale(0.0, 65.0, 160.0, "ms")
        ScanMode.WIFI_RSSI -> MetricScale(-50.0, -67.5, -90.0, "dBm")
    }

    fun color(mode: ScanMode, unit: String, value: Double): Long {
        val t = scale(mode, unit).normalized(value)
        return if (t <= .5f) blend(COOL, MID, t * 2f) else blend(MID, HOT, (t - .5f) * 2f)
    }

    fun extreme(mode: ScanMode, values: List<SpatialValue>): Double? =
        if (mode == ScanMode.WIFI_RSSI) values.minOfOrNull { it.value } else values.maxOfOrNull { it.value }

    private fun blend(a: Long, b: Long, t: Float): Long {
        fun channel(shift: Int): Long {
            val from = ((a shr shift) and 255).toFloat()
            val to = ((b shr shift) and 255).toFloat()
            return (from + (to - from) * t).roundToInt().coerceIn(0, 255).toLong()
        }
        return 0xFF000000L or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }
}
