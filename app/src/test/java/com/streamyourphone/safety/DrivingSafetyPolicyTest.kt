package com.streamyourphone.safety

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingSafetyPolicyTest {

    @Test
    fun neverPausesWhenToggleIsDisabled() {
        assertFalse(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = false, speedMps = 0f))
        assertFalse(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = false, speedMps = 25f))
        assertFalse(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = false, speedMps = -5f))
    }

    @Test
    fun doesNotPauseWhenSpeedIsUnavailable() {
        assertFalse(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = true, speedMps = null))
    }

    @Test
    fun treatsLowJitterAsParked() {
        assertFalse(DrivingSafetyPolicy.isMoving(0f))
        assertFalse(DrivingSafetyPolicy.isMoving(0.4f))
        assertFalse(DrivingSafetyPolicy.isMoving(-0.5f))
        assertFalse(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = true, speedMps = 0.5f))
    }

    @Test
    fun pausesWhenMovingForwardOrReverse() {
        assertTrue(DrivingSafetyPolicy.isMoving(0.6f))
        assertTrue(DrivingSafetyPolicy.isMoving(-2.0f))
        assertTrue(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = true, speedMps = 10f))
        assertTrue(DrivingSafetyPolicy.shouldPauseProjection(parkedOnlyEnabled = true, speedMps = -1.5f))
    }
}
