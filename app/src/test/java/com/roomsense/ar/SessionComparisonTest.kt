package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class SessionComparisonTest {
    private fun session(id: String, values: List<Double>, start: String = "2026-12-22T01:00:00Z",
                        mode: ScanMode = ScanMode.WIFI_RSSI, unit: String = "dBm", ended: Boolean = true) =
        ScanSession(id = id, name = id, frameId = "f-$id", mode = mode, startedAt = start,
            endedAt = if (ended) "2026-12-22T09:00:00Z" else null,
            samples = values.mapIndexed { i, v ->
                RoomSample("p$i-$id", id, i + 1, start, mode,
                    SensorReading(ReadingStatus.VALID, v, unit, "test", start), i.toFloat(), 0f, 0f)
            })

    @Test fun strongerWifiIsBetterAndEarlierSessionIsBefore() {
        val old = session("old", listOf(-80.0, -70.0))
        val new = session("new", listOf(-60.0, -50.0), "2026-12-22T01:00:00.500Z")
        for (r in listOf(SessionComparison.of(old, new), SessionComparison.of(new, old))) {
            assertEquals(20.0, r!!.meanDelta, 1e-9)
            assertEquals("dB", r.deltaUnit)
            assertEquals(-80.0, r.worstBefore, 0.0)
            assertEquals(-60.0, r.worstAfter, 0.0)
            assertEquals(ComparisonVerdict.BETTER, r.verdict)
            assertEquals(BandShare(0.0, .5, .5), r.bandsBefore)
            assertEquals(BandShare(1.0, 0.0, 0.0), r.bandsAfter)
        }
    }
    @Test fun higherLatencyIsWorseAndSmallChangeIsSimilar() {
        fun ms(id: String, v: Double, start: String) = session(id, listOf(v), start, ScanMode.TCP_PUBLIC, "ms")
        val a = ms("a", 20.0, "2026-12-22T01:00:00Z")
        assertEquals(ComparisonVerdict.WORSE, SessionComparison.of(a, ms("b", 40.0, "2026-12-22T02:00:00Z"))!!.verdict)
        assertEquals(ComparisonVerdict.SIMILAR, SessionComparison.of(a, ms("b", 24.0, "2026-12-22T02:00:00Z"))!!.verdict)
    }
    @Test fun rejectsDifferentModeUnitUnfinishedOrSameSession() {
        val a = session("a", listOf(-20.0), mode = ScanMode.SOUND, unit = "dBFS")
        val spl = session("b", listOf(60.0), mode = ScanMode.SOUND, unit = "dB SPL (est.)")
        val wifi = session("c", listOf(-60.0))
        val running = session("d", listOf(-20.0), mode = ScanMode.SOUND, unit = "dBFS", ended = false)
        val empty = session("e", emptyList(), mode = ScanMode.SOUND, unit = "dBFS")
        for (x in listOf(a, spl, wifi, running, empty)) assertNull(SessionComparison.of(a, x))
        val ok = session("f", listOf(-30.0), mode = ScanMode.SOUND, unit = "dBFS")
        assertEquals(listOf(ok), SessionComparison.candidates(a, listOf(a, spl, wifi, running, empty, ok)))
    }
}
