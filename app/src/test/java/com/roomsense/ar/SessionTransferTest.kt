package com.roomsense.ar

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class SessionTransferTest {
    private fun session(id: String = "s-1", name: String = "Ruang kerja", v: Double = -82.0): ScanSession {
        val mode = ScanMode.WIFI_RSSI
        val sample = RoomSample(id = "p-$id", sessionId = id, index = 1,
            timestampIso = "2026-12-22T01:00:01Z", mode = mode,
            reading = SensorReading(ReadingStatus.VALID, v, "dBm", "wifi", "2026-12-22T01:00:00.900Z"),
            x = 1f, y = 1.2f, z = -2f)
        return ScanSession(id = id, name = name, frameId = "f-$id", mode = mode,
            startedAt = "2026-12-22T01:00:00Z", endedAt = "2026-12-22T01:00:02Z", samples = listOf(sample))
    }
    private fun decode(text: String) = SessionTransfer.decode(text.toByteArray(Charsets.UTF_8))
    private fun rejects(text: String) {
        try {
            decode(text)
            fail("Invalid input accepted")
        } catch (_: IllegalArgumentException) {
            // expected
        } catch (_: org.json.JSONException) {
            // expected
        }
    }

    @Test fun importsExistingSingleExport() {
        val s = session()
        assertEquals(listOf(s), decode(ExportCodec.json(s)))
    }
    @Test fun roundTripsBackupWithMultipleSessions() {
        val sessions = listOf(session(), session("s-2", "Kantor", -60.0))
        val file = SessionTransfer.encode(sessions)
        assertEquals(sessions, SessionTransfer.decode(file))
        assertEquals(sessions, SessionTransfer.decode(byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + file))
    }
    @Test fun mergeIgnoresMonotonicProcessTimes() {
        val old = session().let { it.copy(startedElapsedMs = 17, samples = it.samples.map { p -> p.copy(reading = p.reading.copy(elapsedMs = 33)) }) }
        val merge = SessionTransfer.merge(listOf(old), listOf(session()))
        assertEquals(1, merge.duplicates)
        assertEquals(0, merge.added)
        assertEquals(0, merge.conflicts)
        assertEquals(listOf(old), merge.sessions)
    }
    @Test fun mergeSkipsConflictWithoutOverwritingAndAddsNew() {
        val old = session()
        val merge = SessionTransfer.merge(listOf(old), listOf(session(v = -55.0), session("s-2")))
        assertEquals(1, merge.conflicts)
        assertEquals(1, merge.added)
        assertEquals(0, merge.duplicates)
        assertEquals(old, merge.sessions.first { it.id == old.id })
        assertEquals(2, merge.sessions.size)
    }
    @Test fun duplicateIdsInsideBackupAreRejected() {
        val text = ExportCodec.sessionsJson(listOf(session(), session()))
        rejects(text)
    }
    @Test fun rejectsUnsupportedVersionAndCoordinateSystem() {
        val obj = JSONObject(ExportCodec.json(session()))
        rejects(obj.put("schema_version", 2).toString())
        rejects(obj.put("schema_version", 1).put("coordinate_system", "GPS").toString())
    }
    @Test fun rejectsUnfinishedOrInvalidTimestamp() {
        rejects(ExportCodec.json(session().copy(endedAt = null)))
        rejects(ExportCodec.json(session().copy(startedAt = "not-a-time")))
    }
    @Test fun rejectsWrongUnitOrNonNumericValue() {
        val obj = JSONObject(ExportCodec.json(session()))
        val measurement = obj.getJSONArray("samples").getJSONObject(0).getJSONObject("measurement")
        rejects(obj.apply { measurement.put("unit", "ms") }.toString())
        rejects(obj.apply { measurement.put("unit", "dBm").put("value", "-82") }.toString())
    }
    @Test fun rejectsMismatchingSampleSessionAndIndex() {
        val obj = JSONObject(ExportCodec.json(session()))
        val sample = obj.getJSONArray("samples").getJSONObject(0)
        rejects(obj.apply { sample.put("session_id", "not-the-session") }.toString())
        rejects(obj.apply { sample.put("session_id", "s-1").put("index", 1.5) }.toString())
    }
    @Test fun rejectsNonFiniteAfterFloatConversion() {
        val obj = JSONObject(ExportCodec.json(session()))
        obj.getJSONArray("samples").getJSONObject(0).getJSONObject("position").put("x", 1e100)
        rejects(obj.toString())
    }
    @Test fun rejectsDuplicateSampleIdentity() {
        val obj = JSONObject(ExportCodec.json(session()))
        val arr = obj.getJSONArray("samples")
        arr.put(JSONObject(arr.getJSONObject(0).toString()))
        rejects(obj.toString())
    }
    @Test fun rejectsUnsafeIdsAndTrailingObjects() {
        rejects(ExportCodec.json(session().copy(id = "../../path")))
        rejects(ExportCodec.json(session()) + "{}")
    }
    @Test fun handlesBracketsAndQuotesInsideNamesButRejectsDeepStructure() {
        val s = session(name = "Ruang {A} [B] \"uji\"")
        assertEquals(s, decode(ExportCodec.json(s)).single())
        rejects("{\"nest\":" + "[".repeat(40) + "0" + "]".repeat(40) + "}")
    }
    @Test fun boundedReadRejectsOversizedInput() {
        val data = byteArrayOf(1, 2, 3)
        assertArrayEquals(data, SessionTransfer.readBounded(ByteArrayInputStream(data)))
        val stream = object : java.io.InputStream() {
            var position = 0
            override fun read(): Int = if (position++ <= SessionTransfer.MAX_BYTES) 32 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = minOf(len, SessionTransfer.MAX_BYTES + 1 - position)
                if (n <= 0) return -1
                java.util.Arrays.fill(b, off, off + n, 32.toByte())
                position += n
                return n
            }
        }
        try { SessionTransfer.readBounded(stream); fail("oversize accepted") }
        catch (_: IllegalArgumentException) { }
    }
    @Test fun rejectsInvalidUtf8() {
        try { SessionTransfer.decode(byteArrayOf(0xc3.toByte(), 0x28)); fail("invalid UTF-8 accepted") }
        catch (_: IllegalArgumentException) { }
    }
}
