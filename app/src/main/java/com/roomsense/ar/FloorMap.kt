package com.roomsense.ar

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/** Size of the manual map in metres, from the origin corner. A drawing aid, never exported. */
data class RoomSize(val width: Float = 5f, val depth: Float = 4f) {
    companion object {
        private val range = 1f..100f
        fun parse(width: String, depth: String): RoomSize? {
            val w = width.trim().replace(',', '.').toFloatOrNull()
            val d = depth.trim().replace(',', '.').toFloatOrNull()
            return if (w != null && d != null && w in range && d in range) RoomSize(w, d) else null
        }
    }

    /** The whole room, extended when a point was measured outside it. */
    fun boundsWith(points: List<RoomSample>): ReviewBounds {
        val room = ReviewBounds(0.0, width.toDouble(), 0.0, depth.toDouble())
        if (points.isEmpty()) return room
        val p = SpatialReview.bounds(points, ReviewProjection.TOP)
        return ReviewBounds(min(room.minX, p.minX), max(room.maxX, p.maxX), min(room.minV, p.minV), max(room.maxV, p.maxV))
    }
}

/** One square of the estimated floor map; x and z are its centre. */
data class FloorCell(val x: Double, val z: Double, val value: Double)
data class FloorField(val cellMetres: Double, val cells: List<FloorCell>)

/**
 * Inverse-distance weighting on the X/Z plane of a manual session. Only squares close to a real
 * point are filled, so unmeasured areas stay empty. A numeric estimate, not a propagation model.
 */
object FloorMap {
    const val REACH_M = 1.25
    const val NEIGHBOR_M = 2.5
    const val MAX_CELLS = 2500
    const val MAX_POINTS = 500
    private const val MIN_CELL_M = 0.1
    private const val MAX_NEIGHBORS = 6
    val EMPTY = FloorField(MIN_CELL_M, emptyList())

    /** Position under a tap, rounded to 10 cm because a finger is no more precise than that. */
    fun position(viewport: ReviewViewport, pixelX: Float, pixelY: Float): ManualPosition? {
        fun snap(v: Double) = (round(v * 10) / 10).toFloat() + 0f
        val x = snap(viewport.worldX(pixelX))
        val z = snap(viewport.worldV(pixelY))
        return if (ManualPosition.isValid(x, z)) ManualPosition(x, z) else null
    }

    /** Bounds of the points with a margin, for a review without a known room size. */
    fun reviewBounds(points: List<RoomSample>): ReviewBounds {
        val b = SpatialReview.bounds(points, ReviewProjection.TOP)
        return ReviewBounds(b.minX - 0.5, b.maxX + 0.5, b.minV - 0.5, b.maxV + 0.5)
    }

    fun build(points: List<RoomSample>, bounds: ReviewBounds): FloorField {
        val samples = points.mapNotNull { p ->
            val value = p.reading.value
            if (value != null && value.isFinite()) Triple(p.x.toDouble(), p.z.toDouble(), value) else null
        }.takeLast(MAX_POINTS)
        // One spot says nothing about the area around it.
        if (samples.distinctBy { it.first to it.second }.size < 2) return EMPTY
        val width = bounds.maxX - bounds.minX
        val depth = bounds.maxV - bounds.minV
        val size = max(MIN_CELL_M, max(sqrt(width * depth / MAX_CELLS) * 1.05, max(width, depth) / MAX_CELLS))
        val columns = ceil(width / size - 1e-9).toInt()
        val rows = ceil(depth / size - 1e-9).toInt()
        val cells = ArrayList<FloorCell>()
        for (row in 0 until rows) for (column in 0 until columns) {
            val x = bounds.minX + (column + 0.5) * size
            val z = bounds.minV + (row + 0.5) * size
            val near = samples.map { (sx, sz, value) -> (sx - x) * (sx - x) + (sz - z) * (sz - z) to value }
                .filter { it.first <= NEIGHBOR_M * NEIGHBOR_M }.sortedBy { it.first }.take(MAX_NEIGHBORS)
            if (near.size < 2 || near[0].first > REACH_M * REACH_M) continue
            var weighted = 0.0
            var weights = 0.0
            near.forEach { (d2, value) ->
                val w = 1.0 / max(d2, 0.01)
                weighted += w * value
                weights += w
            }
            cells.add(FloorCell(x, z, weighted / weights))
        }
        return FloorField(size, cells)
    }
}
