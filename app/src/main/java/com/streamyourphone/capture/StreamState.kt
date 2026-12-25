package com.streamyourphone.capture

import com.streamyourphone.car.CarHostStatus

data class StreamState(
    val isStreaming: Boolean = false,
    val isCarSurfaceConnected: Boolean = false,
    val carHostStatus: CarHostStatus = CarHostStatus.DISCONNECTED,
    val captureMode: CaptureMode = CaptureMode.FULL_MIRROR,
    val scaleMode: ScaleMode = ScaleMode.FIT,
    val rotationDegrees: Int = 0,
    val carSurfaceWidth: Int = 0,
    val carSurfaceHeight: Int = 0,
    val lastVoiceTranscript: String? = null,
    val statusMessage: String? = null,
    val parkedOnlyEnabled: Boolean = true,
    val currentSpeedMps: Float? = null,
    val isPausedBySafety: Boolean = false
) {
    fun nextRotation(): Int = (rotationDegrees + 90) % 360
}
