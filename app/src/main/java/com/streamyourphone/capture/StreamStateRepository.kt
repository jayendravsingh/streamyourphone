package com.streamyourphone.capture

import android.content.Context
import android.content.SharedPreferences
import android.view.Surface
import com.streamyourphone.car.CarConnectionPolicy
import com.streamyourphone.car.CarHostStatus
import com.streamyourphone.safety.DrivingSafetyPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-local state hub shared between MainActivity, MirrorCaptureService,
 * DrivingSafetyMonitor, and Android Auto's StreamCarAppService / MirrorScreen.
 */
object StreamStateRepository {

    private const val PREFS_NAME = "stream_your_phone_prefs"
    private const val KEY_PARKED_ONLY_ENABLED = "parked_only_enabled"

    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(StreamState())
    val state: StateFlow<StreamState> = _state.asStateFlow()

    val frameRenderer: FrameRenderer = FrameRenderer()

    fun init(context: Context) {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        val parkedOnly = sp.getBoolean(KEY_PARKED_ONLY_ENABLED, true)
        _state.value = StreamState(parkedOnlyEnabled = parkedOnly)
        frameRenderer.setPausedBySafety(false)
    }

    fun resetForFreshProcess() {
        _state.value = StreamState()
        frameRenderer.setPausedBySafety(false)
    }

    fun setParkedOnlyEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_PARKED_ONLY_ENABLED, enabled)?.apply()
        val paused = DrivingSafetyPolicy.shouldPauseProjection(enabled, _state.value.currentSpeedMps)
        _state.update {
            it.copy(
                parkedOnlyEnabled = enabled,
                isPausedBySafety = paused
            )
        }
        frameRenderer.setPausedBySafety(paused)
    }

    fun updateVehicleSpeed(speedMps: Float?) {
        val current = _state.value
        val paused = DrivingSafetyPolicy.shouldPauseProjection(current.parkedOnlyEnabled, speedMps)
        _state.update {
            it.copy(
                currentSpeedMps = speedMps,
                isPausedBySafety = paused
            )
        }
        frameRenderer.setPausedBySafety(paused)
    }

    fun setStreaming(active: Boolean, message: String? = null) {
        _state.update {
            it.copy(
                isStreaming = active,
                statusMessage = message
            )
        }
    }

    fun setCaptureMode(mode: CaptureMode) {
        _state.update { it.copy(captureMode = mode) }
    }

    fun toggleCaptureMode(): CaptureMode {
        val next = _state.value.captureMode.toggled()
        setCaptureMode(next)
        return next
    }

    fun setScaleMode(mode: ScaleMode) {
        _state.update { it.copy(scaleMode = mode) }
        frameRenderer.setScaleMode(mode)
    }

    fun toggleScaleMode(): ScaleMode {
        val next = _state.value.scaleMode.toggled()
        setScaleMode(next)
        return next
    }

    fun rotate90(): Int {
        val next = _state.value.nextRotation()
        setRotation(next)
        return next
    }

    fun setRotation(degrees: Int) {
        val normalized = ((degrees % 360) + 360) % 360
        val snapped = (normalized / 90) * 90
        _state.update { it.copy(rotationDegrees = snapped) }
        frameRenderer.setRotationDegrees(snapped)
    }

    fun setLastVoiceTranscript(text: String?, statusMessage: String? = null) {
        _state.update {
            it.copy(
                lastVoiceTranscript = text,
                statusMessage = statusMessage ?: it.statusMessage
            )
        }
    }

    fun setCarHostStatus(status: CarHostStatus): Boolean {
        val current = _state.value
        val shouldAutoStop = CarConnectionPolicy.shouldAutoStopOnTransition(
            previous = current.carHostStatus,
            next = status,
            isStreaming = current.isStreaming
        )
        _state.update { it.copy(carHostStatus = status) }
        return shouldAutoStop
    }

    fun onCarSurfaceAvailable(surface: Surface, width: Int, height: Int) {
        _state.update {
            it.copy(
                isCarSurfaceConnected = true,
                carHostStatus = if (it.carHostStatus == CarHostStatus.DISCONNECTED) {
                    CarHostStatus.PROJECTED
                } else {
                    it.carHostStatus
                },
                carSurfaceWidth = width,
                carSurfaceHeight = height
            )
        }
        frameRenderer.attachCarSurface(surface, width, height)
    }

    fun onCarSurfaceDestroyed() {
        _state.update {
            it.copy(
                isCarSurfaceConnected = false,
                carSurfaceWidth = 0,
                carSurfaceHeight = 0
            )
        }
        frameRenderer.detachCarSurface()
    }
}
