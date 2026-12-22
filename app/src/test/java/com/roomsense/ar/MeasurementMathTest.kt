package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class MeasurementMathTest {
    @Test fun rmsHalfScaleAndSilence() {
        assertEquals(-6.0206, MeasurementMath.dbfs(0.25, 1), 0.0001)
        assertEquals(-120.0, MeasurementMath.dbfs(0.0, 16), 0.0001)
        assertEquals(65.0, MeasurementMath.calibratedDb(-30.0, 95.0), 0.0001)
        assertEquals(-30.0, MeasurementMath.calibratedDb(-30.0, null), 0.0001)
    }

    @Test fun freshReadingsMustBeValidAndFinite() {
        val r = SensorReading(ReadingStatus.VALID, value = 42.0, elapsedMs = 1000)
        assertTrue(r.isFresh(1200))
        assertFalse(r.isFresh(4000))
        assertFalse(r.isFresh(999))
        assertFalse(r.copy(value = Double.NaN).isFresh(1200))
        assertFalse(r.copy(status = ReadingStatus.TIMEOUT).isFresh(1200))
        assertFalse(SensorReading().isFresh(1200))
    }

    @Test fun sampleDistanceAndFiniteCoordinates() {
        assertTrue(MeasurementMath.shouldSample(null, floatArrayOf(0f, 0f, 0f)))
        assertFalse(MeasurementMath.shouldSample(floatArrayOf(0f, 0f, 0f), floatArrayOf(0.39f, 0f, 0f)))
        assertTrue(MeasurementMath.shouldSample(floatArrayOf(0f, 0f, 0f), floatArrayOf(0f, 0.4f, 0f)))
        assertFalse(MeasurementMath.shouldSample(null, floatArrayOf(Float.NaN, 0f, 0f)))
    }

    @Test fun differentMetricsUseDifferentThresholds() {
        val r = SensorReading(ReadingStatus.VALID, -50.0, "dBm")
        assertEquals(0xFF10B981, MeasurementMath.color(ScanMode.WIFI_RSSI, r))
        assertEquals(0xFFEF4444, MeasurementMath.color(ScanMode.WIFI_RSSI, r.copy(value = -85.0)))
        assertEquals(0xFFEF4444, MeasurementMath.color(ScanMode.TCP_PUBLIC, r.copy(value = 101.0, unit = "ms")))
    }

    @Test fun targetValidation() {
        assertEquals("192.168.1.5:8080", TcpTarget("192.168.1.5", 8080).toString())
        assertThrows(IllegalArgumentException::class.java) { TcpTarget("http://example.com", 443) }
        assertThrows(IllegalArgumentException::class.java) { TcpTarget("192.168.1.5", 0) }
    }
}
