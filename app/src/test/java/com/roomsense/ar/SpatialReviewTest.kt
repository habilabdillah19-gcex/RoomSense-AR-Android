package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class SpatialReviewTest {
    private fun point(i: Int, x: Float = i.toFloat(), y: Float = 0f, z: Float = 0f,
        value: Double? = -40.0 - i, status: ReadingStatus = ReadingStatus.VALID,
        unit: String = "dBm", sessionId: String = "s", mode: ScanMode = ScanMode.WIFI_RSSI) =
        RoomSample(id = "p$i", sessionId = sessionId, index = i, timestampIso = "2026-01-01T00:00:00Z",
            mode = mode, reading = SensorReading(status, value, unit), x = x, y = y, z = z)
    private fun session(points: List<RoomSample>) =
        ScanSession(id = "s", name = "Room", frameId = "frame", mode = ScanMode.WIFI_RSSI, samples = points)

    @Test fun eligibleDoesNotMixSessionsAndRejectsInvalidCoordinates() {
        val good = point(1)
        val points = listOf(point(0), point(2, x = Float.NaN), point(3, value = Double.NaN),
            point(4, status = ReadingStatus.TIMEOUT), point(5, unit = ""), point(6, sessionId = "other"),
            point(7, mode = ScanMode.SOUND), point(8), good)
        assertEquals(listOf("p1", "p8"), SpatialReview.eligible(session(points)).map { it.id })
    }
    @Test fun projectionPreservesAspectRatioInWideViewport() {
        val p = listOf(point(1, 0f, 1f, 0f), point(2, 1f, 2f, 1f))
        val viewport = ReviewViewport(SpatialReview.bounds(p, ReviewProjection.TOP), ReviewProjection.TOP, 600f, 300f)
        val a = viewport.project(p[0]); val b = viewport.project(p[1])
        assertEquals(b.x - a.x, a.y - b.y, .001f)
        assertEquals(1.0, viewport.worldX(b.x), .001)
        assertEquals(1.0, viewport.worldV(b.y), .001)
    }
    @Test fun sideProjectionUsesYNotZ() {
        val p = listOf(point(1, 0f, 0f, 10f), point(2, 0f, 2f, 10f))
        val top = ReviewViewport(SpatialReview.bounds(p, ReviewProjection.TOP), ReviewProjection.TOP, 400f, 400f)
        val side = ReviewViewport(SpatialReview.bounds(p, ReviewProjection.SIDE), ReviewProjection.SIDE, 400f, 400f)
        assertEquals(top.project(p[0]), top.project(p[1]))
        assertTrue(side.project(p[1]).y < side.project(p[0]).y)
    }
    @Test fun degenerateAndEmptyBoundsRemainFinite() {
        val p = listOf(point(1, 5f, 2f, -3f))
        for (a in listOf(p, emptyList())) {
            val v = ReviewViewport(SpatialReview.bounds(a, ReviewProjection.TOP), ReviewProjection.TOP, 340f, 340f)
            assertTrue(v.pixelsPerMetre.isFinite() && v.pixelsPerMetre > 0)
            assertTrue(v.gridMetres.isFinite() && v.gridMetres > 0)
        }
    }
    @Test fun nearestUsesProjectedPositionsAndRadius() {
        val p = listOf(point(1, 0f, 0f, 0f), point(2, 1f, 0f, 1f))
        val v = ReviewViewport(SpatialReview.bounds(p, ReviewProjection.TOP), ReviewProjection.TOP, 400f, 400f, 2f, 20f, -10f)
        val px = v.project(p[1])
        assertEquals(p[1], v.nearest(p, px.x + 2, px.y, 10f))
        assertNull(v.nearest(p, -4000f, -4000f, 10f))
    }
    @Test fun subsetBoundedAndPreservesSelectionAndExtreme() {
        val p = (1..5000).map { point(it) }
        val subset = SpatialReview.renderSubset(p, "p2501", "p4988", 100)
        assertTrue(subset.size <= 100)
        assertTrue(listOf("p1", "p5000", "p2501", "p4988").all { id -> subset.any { it.id == id } })
    }
    @Test fun noLinesOverGapsOrUnitBoundaries() {
        val a = point(1, 0f)
        assertTrue(SpatialReview.linked(a, point(2, 1f)))
        assertFalse(SpatialReview.linked(a, point(3, 1f)))
        assertFalse(SpatialReview.linked(a, point(2, 2f)))
        assertFalse(SpatialReview.linked(a, point(2, 0f, y = 2f)))
        assertFalse(SpatialReview.linked(a, point(2, 1f, unit = "ms")))
    }
    @Test fun wifiExtremeIsMinimumOtherMetricsMaximum() {
        val p = listOf(point(1,value=-43.0), point(2,value=-85.0))
        assertEquals(p[1], SpatialReview.extreme(p, ScanMode.WIFI_RSSI))
        assertEquals(p[0], SpatialReview.extreme(p, ScanMode.SOUND))
    }
}
