package com.streamyourphone.capture

import kotlin.math.roundToInt

/**
 * Pure Kotlin viewport and texture-coordinate calculator for rendering a rotated
 * phone display onto a car head unit surface with FIT or FILL scaling.
 */
object ViewportTransform {

    data class ViewportRect(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    fun normalizeRotation(degrees: Int): Int {
        val mod = ((degrees % 360) + 360) % 360
        return when {
            mod < 45 || mod >= 315 -> 0
            mod < 135 -> 90
            mod < 225 -> 180
            else -> 270
        }
    }

    fun computeViewport(
        sourceWidth: Int,
        sourceHeight: Int,
        targetWidth: Int,
        targetHeight: Int,
        rotationDegrees: Int,
        scaleMode: ScaleMode
    ): ViewportRect {
        if (sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return ViewportRect(0, 0, targetWidth.coerceAtLeast(0), targetHeight.coerceAtLeast(0))
        }

        val normalized = normalizeRotation(rotationDegrees)
        val effSourceW = if (normalized == 90 || normalized == 270) sourceHeight else sourceWidth
        val effSourceH = if (normalized == 90 || normalized == 270) sourceWidth else sourceHeight

        val sourceAspect = effSourceW.toDouble() / effSourceH.toDouble()
        val targetAspect = targetWidth.toDouble() / targetHeight.toDouble()

        val fitByWidth = when (scaleMode) {
            ScaleMode.FIT -> sourceAspect > targetAspect
            ScaleMode.FILL -> sourceAspect < targetAspect
        }

        val drawW: Int
        val drawH: Int
        if (fitByWidth) {
            drawW = targetWidth
            drawH = (targetWidth / sourceAspect).roundToInt().coerceAtLeast(1)
        } else {
            drawH = targetHeight
            drawW = (targetHeight * sourceAspect).roundToInt().coerceAtLeast(1)
        }

        val offsetX = (targetWidth - drawW) / 2
        val offsetY = (targetHeight - drawH) / 2
        return ViewportRect(offsetX, offsetY, drawW, drawH)
    }

    /**
     * Returns UV coordinates matching triangle-strip vertices ordered:
     * bottom-left (-1,-1), bottom-right (1,-1), top-left (-1,1), top-right (1,1).
     * Rotation is clockwise in screen space.
     */
    fun texCoordsForRotation(rotationDegrees: Int): FloatArray =
        when (normalizeRotation(rotationDegrees)) {
            90 -> floatArrayOf(
                1f, 0f,
                1f, 1f,
                0f, 0f,
                0f, 1f
            )
            180 -> floatArrayOf(
                1f, 1f,
                0f, 1f,
                1f, 0f,
                0f, 0f
            )
            270 -> floatArrayOf(
                0f, 1f,
                0f, 0f,
                1f, 1f,
                1f, 0f
            )
            else -> floatArrayOf(
                0f, 0f,
                1f, 0f,
                0f, 1f,
                1f, 1f
            )
        }
}
