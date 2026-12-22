package com.roomsense.ar

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExportCodecTest {
    private fun example(): ScanSession {
        val session = ScanSession(id = "session-1", name = "Ruang, \"A\"", frameId = "frame-a",
            mode = ScanMode.SOUND, startedAt = "2026-01-01T00:00:00Z", endedAt = "2026-01-01T00:00:02Z")
        val sample = RoomSample(id = "sample-1", sessionId = session.id, index = 1,
            timestampIso = "2026-01-01T00:00:01Z", mode = session.mode,
            reading = SensorReading(ReadingStatus.VALID, -25.0, "dBFS", "microphone_rms",
                "2026-01-01T00:00:00.900Z", rawDbfs = -25.0), x = 0.5f, y = 1.5f, z = -1f)
        return session.copy(samples = listOf(sample))
    }

    @Test fun csvEscapingAndNumericFields() {
        val csv = ExportCodec.csv(example())
        assertTrue(csv.contains("\"Ruang, \"\"A\"\"\""))
        assertTrue(csv.contains(",-25.0,"))
        assertTrue(csv.trimEnd().endsWith(",0.5,1.5,-1.0"))
        assertEquals("\"'=1+1\"", ExportCodec.cell("=1+1", true))
        assertEquals("\"a\nb\"", ExportCodec.cell("a\nb"))
    }

    @Test fun jsonAndSessionRoundTrip() {
        val session = example()
        val json = JSONObject(ExportCodec.json(session))
        assertEquals(session.name, json.getString("name"))
        assertEquals("frame-a", json.getString("frame_id"))
        val measurement = json.getJSONArray("samples").getJSONObject(0).getJSONObject("measurement")
        assertEquals(-25.0, measurement.getDouble("value"), 0.0)
        assertTrue(measurement.isNull("calibration_offset_db"))
        assertEquals(listOf(session), ExportCodec.readSessions(ExportCodec.sessionsJson(listOf(session))))
    }

    @Test fun exportsOneSessionOnly() {
        val first = example()
        val second = first.copy(id = "session-2", name = "Other room", samples = emptyList())
        assertFalse(ExportCodec.json(first).contains(second.id))
        assertFalse(ExportCodec.csv(first).contains(second.name))
    }
}
