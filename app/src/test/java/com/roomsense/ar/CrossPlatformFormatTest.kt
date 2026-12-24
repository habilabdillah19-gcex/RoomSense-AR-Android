package com.roomsense.ar

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The files in /shared are read by the unit tests of both apps, so neither format can drift alone. */
class CrossPlatformFormatTest {
    private fun shared(name: String): ByteArray = File("../shared/$name").readBytes()

    @Test fun importsBackupWrittenByTheIosApp() {
        val sessions = SessionTransfer.decode(shared("backup-v1-ios.json"))
        assertEquals(listOf(CoordinateSource.ARKIT, CoordinateSource.MANUAL), sessions.map { it.coordinateSource })
        assertEquals(listOf(ScanMode.SOUND, ScanMode.TCP_PUBLIC), sessions.map { it.mode })
        assertEquals(-41.25, sessions[0].samples[0].reading.value!!, 0.0)
        assertEquals(0.3f, sessions[0].samples[1].x, 0f)
        assertEquals(sessions, SessionTransfer.decode(SessionTransfer.encode(sessions)))
    }
    @Test fun androidSampleStaysCurrent() {
        val sessions = SessionTransfer.decode(shared("backup-v1-android.json"))
        assertEquals(listOf(CoordinateSource.ARCORE, CoordinateSource.MANUAL), sessions.map { it.coordinateSource })
        assertTrue(JSONObject(ExportCodec.sessionsJson(sessions)).similar(JSONObject(shared("backup-v1-android.json").toString(Charsets.UTF_8))))
    }
    @Test fun arkitFrameMustDeclareArkitCoordinates() {
        val text = shared("backup-v1-ios.json").toString(Charsets.UTF_8)
            .replace(CoordinateSource.ARKIT.jsonLabel, CoordinateSource.ARCORE.jsonLabel)
        assertThrows(IllegalArgumentException::class.java) { SessionTransfer.decode(text.toByteArray()) }
    }
}
