package com.streamyourphone.capture

enum class ScaleMode {
    /** Preserves full image with black letterboxing if aspect ratios differ. */
    FIT,

    /** Center-crops image so it fills the entire car display surface. */
    FILL;

    fun toggled(): ScaleMode = if (this == FIT) FILL else FIT
}
