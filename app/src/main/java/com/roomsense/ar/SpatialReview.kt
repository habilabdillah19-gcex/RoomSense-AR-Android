package com.roomsense.ar

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Orthographic projections of saved ARCore-local positions, not a floor plan or a map of the Earth. */
enum class ReviewProjection(val label: String, val verticalAxis: String) {
    TOP("Atas (X/Z)", "Z"), SIDE("Samping (X/Y)", "Y");

    fun vertical(sample: RoomSample): Double = (if (this == TOP) sample.z else sample.y).toDouble()
}

data class ReviewBounds(val minX: Double, val maxX: Double, val minV: Double, val maxV: Double) {
    val centerX: Double get() = (minX + maxX) / 2
    val centerV: Double get() = (minV + maxV) / 2
}

data class ReviewPixel(val x: Float, val y: Float)

/** Aspect-preserving viewport: positive X right, positive Z/Y up, metres on both axes. */
class ReviewViewport(
    private val bounds: ReviewBounds,
    private val projection: ReviewProjection,
    val width: Float,
    val height: Float,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
    paddingPx: Float = 22f
) {
    private val cx = width / 2.0 + panX
    private val cy = height / 2.0 + panY
    val pixelsPerMetre: Double = min(
        max(1.0, width - 2.0 * paddingPx) / max(1.0, bounds.maxX - bounds.minX),
        max(1.0, height - 2.0 * paddingPx) / max(1.0, bounds.maxV - bounds.minV)
    ) * zoom.coerceIn(1f, 4f)
    val gridMetres: Double get() {
        val desired = 70.0 / pixelsPerMetre
        val base = 10.0.pow(floor(log10(desired)))
        val mantissa = desired / base
        return base * when {
            mantissa <= 1.0 -> 1
            mantissa <= 2.0 -> 2
            mantissa <= 5.0 -> 5
            else -> 10
        }
    }

    fun project(sample: RoomSample): ReviewPixel = project(sample.x.toDouble(), projection.vertical(sample))

    fun project(x: Double, v: Double): ReviewPixel = ReviewPixel(
        (cx + (x - bounds.centerX) * pixelsPerMetre).toFloat(),
        (cy - (v - bounds.centerV) * pixelsPerMetre).toFloat()
    )

    fun worldX(pixelX: Float): Double = (pixelX - cx) / pixelsPerMetre + bounds.centerX
    fun worldV(pixelY: Float): Double = (cy - pixelY) / pixelsPerMetre + bounds.centerV

    fun nearest(points: List<RoomSample>, pixelX: Float, pixelY: Float, radiusPx: Float): RoomSample? {
        var best: RoomSample? = null
        var distanceSq = radiusPx * radiusPx
        points.forEach { point ->
            val p = project(point)
            val dx = pixelX - p.x
            val dy = pixelY - p.y
            val d = dx * dx + dy * dy
            if (d <= distanceSq) {
                distanceSq = d
                best = point
            }
        }
        return best
    }
}

/** Pure, testable replay calculations; no new sensor reads, interpolation or changes to session data. */
object SpatialReview {
    const val MAX_RENDER_POINTS = 1500

    fun eligible(session: ScanSession): List<RoomSample> =
        session.samples.asSequence()
            .filter { s ->
                s.sessionId == session.id && s.mode == session.mode && s.index > 0 &&
                    s.reading.status == ReadingStatus.VALID && s.reading.value?.isFinite() == true &&
                    s.reading.unit.isNotBlank() && s.x.isFinite() && s.y.isFinite() && s.z.isFinite()
            }.sortedBy { it.index }.toList()

    fun bounds(points: List<RoomSample>, projection: ReviewProjection): ReviewBounds {
        if (points.isEmpty()) return ReviewBounds(-0.5, 0.5, -0.5, 0.5)
        return ReviewBounds(
            points.minOf { it.x.toDouble() }, points.maxOf { it.x.toDouble() },
            points.minOf { projection.vertical(it) }, points.maxOf { projection.vertical(it) }
        )
    }

    fun extreme(points: List<RoomSample>, mode: ScanMode): RoomSample? =
        if (mode == ScanMode.WIFI_RSSI) points.minByOrNull { checkNotNull(it.reading.value) }
        else points.maxByOrNull { checkNotNull(it.reading.value) }

    /** Display a bounded, evenly spaced subset; first/last, worst and selected always remain visible. */
    fun renderSubset(
        points: List<RoomSample>,
        selectedId: String?,
        extremeId: String?,
        limit: Int = MAX_RENDER_POINTS
    ): List<RoomSample> {
        require(limit >= 4)
        if (points.size <= limit) return points
        val picked = linkedMapOf<String, RoomSample>()
        fun add(p: RoomSample) { if (picked.size < limit) picked[p.id] = p }
        add(points.first())
        add(points.last())
        points.firstOrNull { it.id == selectedId }?.let(::add)
        points.firstOrNull { it.id == extremeId }?.let(::add)
        val remaining = limit - picked.size
        val stride = ceil(points.size.toDouble() / max(1, remaining)).toInt()
        for (i in points.indices step stride) add(points[i])
        // Fill any gaps due to preserved IDs also falling on a stride.
        for (p in points) {
            if (picked.size >= limit) break
            add(p)
        }
        return picked.values.sortedBy { it.index }
    }

    /** Only draw short links between consecutive observations in the same unit/frame. */
    fun linked(a: RoomSample, b: RoomSample): Boolean {
        if (b.index.toLong() - a.index != 1L || a.sessionId != b.sessionId ||
            a.mode != b.mode || a.reading.unit != b.reading.unit) return false
        val dx = a.x.toDouble() - b.x
        val dy = a.y.toDouble() - b.y
        val dz = a.z.toDouble() - b.z
        return dx * dx + dy * dy + dz * dz <= 1.1 * 1.1
    }
}
