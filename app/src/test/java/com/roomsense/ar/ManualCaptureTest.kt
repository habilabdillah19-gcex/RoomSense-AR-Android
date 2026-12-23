package com.roomsense.ar

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ManualCaptureTest {
    private val t = "2026-12-23T01:00:00Z"
    private val reading = SensorReading(ReadingStatus.VALID, -66.0, "dBm", "wifi_rssi", t, 1500)
    private fun session() = ScanSession(id = "manual-session", name = "Ruang kerja",
        frameId = CoordinateSource.newManualFrameId(), mode = ScanMode.WIFI_RSSI,
        startedAt = t, startedElapsedMs = 1000)
    private fun capture(s: ScanSession = session(), r: SensorReading = reading, now: Long = 1600) =
        ManualCapture.capture(s, ManualPosition(2.5f, -1f), r, now, t)
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Invalid manual point accepted") } catch (_: IllegalArgumentException) { }
    }

    @Test fun localCoordinatesAreExplicitAndFinite() {
        assertEquals(ManualPosition(1.25f, -2f), ManualPosition.parse("1,25", "-2"))
        for (bad in listOf("", "NaN", "Infinity", "1001", "abc", "1,2,3")) {
            assertNull(ManualPosition.parse(bad, "0"))
        }
    }
    @Test fun realReadingIsStoredWithManualFloorPosition() {
        val s = session()
        val p = capture(s)
        assertEquals(CoordinateSource.MANUAL, s.coordinateSource)
        assertEquals(reading, p.reading)
        assertEquals(s.id, p.sessionId)
        assertEquals(2.5f, p.x, 0f)
        assertEquals(0f, p.y, 0f)
        assertEquals(-1f, p.z, 0f)
        assertEquals(1, p.index)
    }
    @Test fun rejectsStaleOrInvalidSensorData() {
        rejects { capture(r = reading.copy(status = ReadingStatus.TIMEOUT)) }
        rejects { capture(r = reading.copy(value = Double.NaN)) }
        rejects { capture(now = 4100) }
        rejects { capture(r = reading.copy(elapsedMs = 999)) }
        rejects { capture(r = reading.copy(elapsedMs = 1700)) }
        rejects { capture(r = reading.copy(unit = "ms")) }
    }
    @Test fun rejectsRepeatedReadingAndAllowsNextFreshReading() {
        val s = session()
        val previous = capture(s)
        val ongoing = s.copy(samples = listOf(previous))
        rejects { capture(ongoing) }
        val next = capture(ongoing, reading.copy(elapsedMs = 1700), 1800)
        assertEquals(2, next.index)
    }
    @Test fun rejectsArFrameOrCompletedSession() {
        rejects { capture(session().copy(frameId = "ar-frame")) }
        rejects { capture(session().copy(endedAt = t)) }
    }
    @Test fun distinctManualFramesPerSession() {
        assertNotEquals(session().frameId, session().frameId)
        assertEquals(CoordinateSource.ARCORE, CoordinateSource.fromFrameId("existing-frame"))
    }
    @Test fun manualAndArBackupRoundTripWithCoordinateSource() {
        val s = session()
        val completed = s.copy(endedAt = t, samples = listOf(capture(s)))
        val ar = completed.copy(id = "old-ar", frameId = "ar-frame", samples = emptyList())
        val decoded = SessionTransfer.decode(SessionTransfer.encode(listOf(completed, ar)))
        assertEquals(CoordinateSource.MANUAL, decoded[0].coordinateSource)
        assertEquals(CoordinateSource.ARCORE, decoded[1].coordinateSource)
        assertEquals(2.5f, decoded[0].samples.single().x, 0f)
        assertEquals(CoordinateSource.MANUAL.jsonLabel, JSONObject(ExportCodec.json(completed)).getString("coordinate_system"))
        assertTrue(ExportCodec.csv(completed).contains(CoordinateSource.MANUAL.jsonLabel))
    }
    @Test fun rejectsMislabelledManualCoordinateSystemAndMeasuredHeight() {
        val s = session()
        val completed = s.copy(endedAt = t, samples = listOf(capture(s)))
        val obj = JSONObject(ExportCodec.json(completed))
        rejects { SessionTransfer.decode(obj.put("coordinate_system", CoordinateSource.ARCORE.jsonLabel).toString().toByteArray()) }
        val invalidHeight = completed.copy(samples = completed.samples.map { it.copy(y = 1f) })
        rejects { SessionTransfer.encode(listOf(invalidHeight)) }
    }
}
