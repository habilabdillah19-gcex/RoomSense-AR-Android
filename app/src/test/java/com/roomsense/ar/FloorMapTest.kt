package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class FloorMapTest {
    private val t = "2026-12-24T01:00:00Z"
    private fun point(i: Int, x: Float, z: Float, v: Double) = RoomSample("p$i", "s", i, t, ScanMode.WIFI_RSSI,
        SensorReading(ReadingStatus.VALID, v, "dBm", "test", t), x, 0f, z)

    @Test fun roomSizeIsBoundedAndGrowsWithPoints() {
        assertEquals(RoomSize(3.5f, 4f), RoomSize.parse("3,5", " 4 "))
        for (bad in listOf("", "0", "101", "NaN", "abc")) assertNull(RoomSize.parse(bad, "4"))
        val room = RoomSize(5f, 4f)
        assertEquals(ReviewBounds(0.0, 5.0, 0.0, 4.0), room.boundsWith(listOf(point(1, 1f, 1f, -50.0))))
        assertEquals(ReviewBounds(-1.0, 5.0, 0.0, 6.0), room.boundsWith(listOf(point(1, -1f, 6f, -50.0))))
    }
    @Test fun tapIsRoundedToTenCentimetres() {
        val view = ReviewViewport(RoomSize(5f, 4f).boundsWith(emptyList()), ReviewProjection.TOP, 500f, 400f, paddingPx = 0f)
        assertEquals(ManualPosition(1.2f, 3f), FloorMap.position(view, 123f, 104f))
        val origin = FloorMap.position(view, 0f, 400f)!!
        assertEquals("0.0", origin.x.toString())
        assertEquals("0.0", origin.z.toString())
    }
    @Test fun estimatesOnlyNearRealPoints() {
        val bounds = RoomSize(10f, 4f).boundsWith(emptyList())
        val field = FloorMap.build(listOf(point(1, 1f, 1f, -40.0), point(2, 2f, 1f, -80.0)), bounds)
        val mid = field.cells.minByOrNull { (it.x - 1.5) * (it.x - 1.5) + (it.z - 1.0) * (it.z - 1.0) }!!
        assertEquals(-60.0, mid.value, 4.0)
        assertTrue(field.cells.all { it.value in -80.0..-40.0 })
        assertTrue(field.cells.none { it.x > 2 + FloorMap.REACH_M })
        assertTrue(field.cells.all { it.x in 0.0..10.0 && it.z in 0.0..4.0 })
    }
    @Test fun needsTwoDifferentSpotsAndRespectsLimit() {
        val bounds = RoomSize(5f, 4f).boundsWith(emptyList())
        assertTrue(FloorMap.build(listOf(point(1, 1f, 1f, -40.0), point(2, 1f, 1f, -50.0)), bounds).cells.isEmpty())
        assertTrue(FloorMap.build(listOf(point(1, 0f, 0f, -40.0), point(2, 4f, 4f, -50.0)), bounds).cells.isEmpty())
        val grid = (0 until 900).map { point(it + 1, (it % 30).toFloat(), (it / 30).toFloat(), -50.0) }
        val size = FloorMap.build(grid, RoomSize(29f, 29f).boundsWith(grid)).cells.size
        assertTrue("$size", size in 1000..FloorMap.MAX_CELLS)
    }
}
