package com.roomsense.ar

import org.junit.Assert.*
import org.junit.Test

class ArGuidanceTest {
    @Test fun trackingFailureKeepsFrameAndShowsActionableGuidance() {
        for (reason in listOf("INSUFFICIENT_LIGHT", "EXCESSIVE_MOTION", "INSUFFICIENT_FEATURES", "CAMERA_UNAVAILABLE", "BAD_STATE", "UNKNOWN")) {
            val status = trackingStatus(reason, "frame")
            assertEquals("frame", status.frameId)
            assertFalse(status.tracking)
            assertFalse(status.guidance.isNullOrBlank())
        }
    }
    @Test fun unsupportedDeviceKeepsReviewAvailableAndAvoidsRetryLoop() {
        val status = arSetupFailure("UnavailableDeviceNotCompatibleException")
        assertFalse(status.canRetry)
        assertTrue(status.unsupported)
        assertNull(status.frameId)
        assertTrue(status.guidance.orEmpty().contains("tinjauan"))
        assertTrue(arSetupFailure("CameraNotAvailableException").canRetry)
    }
}
