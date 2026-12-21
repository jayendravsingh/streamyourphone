package com.streamyourphone.capture

enum class CaptureMode {
    /** Captures the full phone display. */
    FULL_MIRROR,

    /**
     * Uses Android 14+ per-app / user-choice MediaProjection dialog when available;
     * falls back to full-display capture on Android 13 and below.
     */
    APP_CAST;

    fun toggled(): CaptureMode = if (this == FULL_MIRROR) APP_CAST else FULL_MIRROR
}
