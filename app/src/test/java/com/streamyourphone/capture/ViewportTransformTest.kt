package com.streamyourphone.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ViewportTransformTest {

    @Test
    fun fitPortraitOnLandscapeLetterboxesHorizontally() {
        val vp = ViewportTransform.computeViewport(
            sourceWidth = 1080,
            sourceHeight = 2160,
            targetWidth = 1280,
            targetHeight = 720,
            rotationDegrees = 0,
            scaleMode = ScaleMode.FIT
        )
        assertEquals(720, vp.height)
        assertEquals(360, vp.width)
        assertEquals(460, vp.x)
        assertEquals(0, vp.y)
    }

    @Test
    fun fillPortraitOnLandscapeExpandsVertically() {
        val vp = ViewportTransform.computeViewport(
            sourceWidth = 1080,
            sourceHeight = 2160,
            targetWidth = 1280,
            targetHeight = 720,
            rotationDegrees = 0,
            scaleMode = ScaleMode.FILL
        )
        assertEquals(1280, vp.width)
        assertEquals(2560, vp.height)
        assertEquals(0, vp.x)
        assertEquals(-920, vp.y)
    }

    @Test
    fun rotate90SwapsEffectiveSourceAspectRatio() {
        // 1080x2160 rotated 90 degrees becomes 2160x1080 (2:1 landscape)
        val vp = ViewportTransform.computeViewport(
            sourceWidth = 1080,
            sourceHeight = 2160,
            targetWidth = 1280,
            targetHeight = 720,
            rotationDegrees = 90,
            scaleMode = ScaleMode.FIT
        )
        assertEquals(1280, vp.width)
        assertEquals(640, vp.height)
        assertEquals(0, vp.x)
        assertEquals(40, vp.y)
    }

    @Test
    fun normalizeRotationSnapsAndWraps() {
        assertEquals(0, ViewportTransform.normalizeRotation(0))
        assertEquals(0, ViewportTransform.normalizeRotation(360))
        assertEquals(90, ViewportTransform.normalizeRotation(90))
        assertEquals(270, ViewportTransform.normalizeRotation(-90))
        assertEquals(180, ViewportTransform.normalizeRotation(175))
    }

    @Test
    fun texCoordsForZeroAnd180AreExact() {
        assertArrayEquals(
            floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f),
            ViewportTransform.texCoordsForRotation(0),
            0.0001f
        )
        assertArrayEquals(
            floatArrayOf(1f, 1f, 0f, 1f, 1f, 0f, 0f, 0f),
            ViewportTransform.texCoordsForRotation(180),
            0.0001f
        )
    }

    @Test
    fun invalidDimensionsReturnSafeRect() {
        val vp = ViewportTransform.computeViewport(0, 0, 800, 480, 0, ScaleMode.FIT)
        assertEquals(800, vp.width)
        assertEquals(480, vp.height)
        assertEquals(0, vp.x)
        assertEquals(0, vp.y)
    }
}
