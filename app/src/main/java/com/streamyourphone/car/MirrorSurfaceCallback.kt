package com.streamyourphone.car

import android.util.Log
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import com.streamyourphone.capture.StreamStateRepository

/**
 * Receives Android Auto's display Surface lifecycle events and binds them
 * to the shared OpenGL ES FrameRenderer.
 *
 * View-only mode: raw screen touch injection into phone apps is intentionally omitted;
 * all stream controls are surfaced via Android Auto's ActionStrip and voice commands.
 */
class MirrorSurfaceCallback : SurfaceCallback {

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface ?: return
        val width = surfaceContainer.width
        val height = surfaceContainer.height
        Log.d(TAG, "onSurfaceAvailable ${width}x$height valid=${surface.isValid}")
        if (width <= 0 || height <= 0) return
        StreamStateRepository.onCarSurfaceAvailable(surface, width, height)
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        Log.d(TAG, "onSurfaceDestroyed")
        StreamStateRepository.onCarSurfaceDestroyed()
    }

    companion object {
        private const val TAG = "MirrorSurfaceCallback"
    }
}
