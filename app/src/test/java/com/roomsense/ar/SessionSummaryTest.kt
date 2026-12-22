package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class SessionSummaryTest {
    private fun sample(value: Double?, unit: String, status: ReadingStatus = ReadingStatus.VALID) =
        RoomSample(sessionId = "session", index = 1, timestampIso = "2026-01-01T00:00:00Z",
            mode = ScanMode.SOUND, reading = SensorReading(status, value, unit), x = 0f, y = 0f, z = 0f)

    @Test fun calculatesNegativeReadings() {
        val stats = SessionSummary.calculate(listOf(sample(-82.0, "dBm"), sample(-46.0, "dBm"))).single()
        assertEquals(2, stats.count)
        assertEquals(-82.0, stats.minimum, 0.0)
        assertEquals(-64.0, stats.mean, 0.0)
        assertEquals(-46.0, stats.maximum, 0.0)
    }
    @Test fun excludesInvalidAndSeparatesUnits() {
        val stats = SessionSummary.calculate(listOf(sample(-50.0, "dBFS"), sample(48.0, "dB SPL"),
            sample(Double.NaN, "dBFS"), sample(null, "dBFS"), sample(1.0, "dBFS", ReadingStatus.ERROR),
            sample(1.0, "")))
        assertEquals(listOf("dBFS", "dB SPL"), stats.map { it.unit })
        assertTrue(stats.all { it.count == 1 })
    }
    @Test fun emptySessionHasNoSummary() {
        assertTrue(SessionSummary.calculate(emptyList()).isEmpty())
    }
}
