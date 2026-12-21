package com.streamyourphone.capture

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamStateTest {

    @Test
    fun nextRotationCyclesThroughFourOrientations() {
        assertEquals(90, StreamState(rotationDegrees = 0).nextRotation())
        assertEquals(180, StreamState(rotationDegrees = 90).nextRotation())
        assertEquals(270, StreamState(rotationDegrees = 180).nextRotation())
        assertEquals(0, StreamState(rotationDegrees = 270).nextRotation())
    }

    @Test
    fun modeAndScaleToggleCorrectly() {
        assertEquals(CaptureMode.APP_CAST, CaptureMode.FULL_MIRROR.toggled())
        assertEquals(CaptureMode.FULL_MIRROR, CaptureMode.APP_CAST.toggled())
        assertEquals(ScaleMode.FILL, ScaleMode.FIT.toggled())
        assertEquals(ScaleMode.FIT, ScaleMode.FILL.toggled())
    }
}
