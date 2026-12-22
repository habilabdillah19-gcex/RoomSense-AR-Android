package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class SpatialHeatmapTest {
    private fun sample(index: Int, x: Float, y: Float, z: Float, value: Double) =
        SpatialValue(index, Vec3(x, y, z), value)

    @Test fun midpointUsesInverseDistanceWeighting() {
        val input = listOf(sample(1, 0f, 0f, 0f, 20.0), sample(2, .8f, 0f, 0f, 80.0))
        val cells = SpatialHeatmap.build(input)
        val mid = cells.first { it.position.distanceSquared(Vec3(.4f, 0f, 0f)) < .00001f }
        assertEquals(50.0, mid.value, .0001)
        assertEquals(2, mid.support)
        assertTrue(cells.all { it.value in 20.0..80.0 })
    }

    @Test fun noEstimatesForOneSampleOrLargeGap() {
        val a = sample(1, 0f, 0f, 0f, 10.0)
        assertTrue(SpatialHeatmap.build(listOf(a)).isEmpty())
        assertTrue(SpatialHeatmap.build(listOf(a, sample(2, 1.5f, 0f, 0f, 20.0))).isEmpty())
        assertTrue(SpatialHeatmap.build(listOf(a, sample(3, .6f, 0f, 0f, 20.0))).isEmpty())
    }

    @Test fun estimatesAreSpatialAndInsideSegmentSupport() {
        val a = sample(1, 0f, 0f, 0f, -60.0)
        val b = sample(2, 0f, .8f, 0f, -80.0)
        val cells = SpatialHeatmap.build(listOf(a, b))
        assertTrue(cells.any { it.position.y in 0.2f..0.6f && it.position.x != 0f })
        assertTrue(cells.all { SpatialHeatmap.inSegmentTube(it.position, a.position, b.position) })
        assertTrue(cells.none { it.position.distanceSquared(a.position) < .11f * .11f })
        assertTrue(cells.none { it.position.distanceSquared(b.position) < .11f * .11f })
        assertFalse(SpatialHeatmap.inSegmentTube(Vec3(0f, 1f, 0f), a.position, b.position))
    }

    @Test fun invalidSamplesAndOutputCapsAreHandled() {
        val input = (1..120).map { sample(it, it * .4f, 0f, 0f, it.toDouble()) }
        val cells = SpatialHeatmap.build(input)
        assertTrue(cells.isNotEmpty())
        assertTrue(cells.size <= SpatialHeatmap.MAX_CELLS)
        assertEquals(5, SpatialHeatmap.build(input, 5).size)
        assertTrue(SpatialHeatmap.build(listOf(sample(1, Float.NaN, 0f, 0f, 10.0),
            sample(2, .4f, 0f, 0f, 20.0))).isEmpty())
    }

    @Test fun scalesAreContinuousAndInvertWifi() {
        val wifi = HeatmapPalette.scale(ScanMode.WIFI_RSSI, "dBm")
        assertEquals(0f, wifi.normalized(-50.0), .001f)
        assertEquals(.5f, wifi.normalized(-67.5), .001f)
        assertEquals(1f, wifi.normalized(-90.0), .001f)
        assertEquals(HeatmapPalette.COOL, HeatmapPalette.color(ScanMode.WIFI_RSSI, "dBm", -50.0))
        assertEquals(HeatmapPalette.HOT, HeatmapPalette.color(ScanMode.WIFI_RSSI, "dBm", -90.0))
        val c = HeatmapPalette.color(ScanMode.TCP_PUBLIC, "ms", 30.0)
        assertNotEquals(HeatmapPalette.COOL, c)
        assertNotEquals(HeatmapPalette.MID, c)
        assertEquals(HeatmapPalette.MID, HeatmapPalette.color(ScanMode.TCP_PUBLIC, "ms", 65.0))
    }

    @Test fun extremeValuesUseMeasuredSamplesOnly() {
        val samples = listOf(sample(1, 0f, 0f, 0f, -60.0), sample(2, .4f, 0f, 0f, -85.0))
        assertEquals(-85.0, HeatmapPalette.extreme(ScanMode.WIFI_RSSI, samples)!!, 0.001)
        assertEquals(-60.0, HeatmapPalette.extreme(ScanMode.SOUND, samples)!!, 0.001)
        assertNull(HeatmapPalette.extreme(ScanMode.SOUND, emptyList()))
    }
}
