package com.streamyourphone.car

import android.Manifest
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.PackageManager
import android.view.Display
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.streamyourphone.R
import com.streamyourphone.capture.CaptureMode
import com.streamyourphone.capture.MirrorCaptureService
import com.streamyourphone.capture.ScaleMode
import com.streamyourphone.capture.StreamStateRepository
import com.streamyourphone.control.VoiceCommand
import com.streamyourphone.control.VoiceCommandRunner
import com.streamyourphone.safety.DrivingSafetyMonitor
import com.streamyourphone.ui.MainActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Primary Android Auto screen backed by [NavigationTemplate] so the app can render
 * mirrored/cast frames onto the host-provided surface via [MirrorSurfaceCallback].
 *
 * All interactions are view-only ActionStrip buttons (strictly within the 4-action
 * limit and max 1 text title constraint of NavigationTemplate) plus voice commands.
 */
class MirrorScreen(carContext: CarContext) : Screen(carContext) {

    private val surfaceCallback = MirrorSurfaceCallback()
    private val safetyMonitor = DrivingSafetyMonitor(carContext)
    private var stateJob: Job? = null
    private var voiceRunner: VoiceCommandRunner? = null
    private var lastPausedBySafety: Boolean = false

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                carContext.getCarService(AppManager::class.java)
                    .setSurfaceCallback(surfaceCallback)
                safetyMonitor.start()
                stateJob = owner.lifecycleScope.launch {
                    StreamStateRepository.state.collectLatest { state ->
                        if (state.isPausedBySafety && !lastPausedBySafety && state.isStreaming) {
                            showToast("Paused while moving (parked-only guard on)")
                        } else if (!state.isPausedBySafety && lastPausedBySafety && state.isStreaming) {
                            showToast("Vehicle parked — stream resumed")
                        }
                        lastPausedBySafety = state.isPausedBySafety
                        invalidate()
                    }
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                safetyMonitor.stop()
                voiceRunner?.stop()
                voiceRunner = null
                stateJob?.cancel()
                stateJob = null
                carContext.getCarService(AppManager::class.java)
                    .setSurfaceCallback(null)
            }
        })
    }

    override fun onGetTemplate(): Template {
        val state = StreamStateRepository.state.value

        val startStopIcon = icon(
            if (state.isStreaming) R.drawable.ic_stop else R.drawable.ic_play
        )
        val startStopTitle = carContext.getString(
            if (state.isStreaming) R.string.action_stop else R.string.action_start
        )

        val modeIcon = icon(
            if (state.captureMode == CaptureMode.APP_CAST) R.drawable.ic_cast else R.drawable.ic_mirror
        )

        // Exactly 4 actions, only 1 with a custom title (Car App Library constraint).
        val actionStrip = ActionStrip.Builder()
            .addAction(
                Action.Builder()
                    .setIcon(startStopIcon)
                    .setTitle(startStopTitle)
                    .setOnClickListener { handleStartStop(state.isStreaming, state.captureMode) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(modeIcon)
                    .setOnClickListener { handleToggleMode(state.isStreaming) }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_rotate))
                    .setOnClickListener { handleRotate() }
                    .build()
            )
            .addAction(
                Action.Builder()
                    .setIcon(icon(R.drawable.ic_mic))
                    .setOnClickListener { handleVoiceCommand() }
                    .build()
            )
            .build()

        val builder = NavigationTemplate.Builder()
            .setActionStrip(actionStrip)

        if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_2) {
            val mapActionStrip = ActionStrip.Builder()
                .addAction(
                    Action.Builder()
                        .setIcon(icon(R.drawable.ic_scale))
                        .setOnClickListener { handleToggleScale() }
                        .build()
                )
                .build()
            builder.setMapActionStrip(mapActionStrip)
        }

        return builder.build()
    }

    private fun handleStartStop(isStreaming: Boolean, mode: CaptureMode) {
        if (isStreaming) {
            MirrorCaptureService.stop(carContext)
            showToast("Stream stopped")
        } else {
            openPhoneToStart(mode)
        }
    }

    private fun handleToggleMode(isStreaming: Boolean) {
        val next = StreamStateRepository.toggleCaptureMode()
        val label = if (next == CaptureMode.APP_CAST) "Cast app mode" else "Mirror screen mode"
        if (isStreaming) {
            showToast("$label — approve on phone to switch")
            openPhoneToStart(next)
        } else {
            showToast(label)
        }
    }

    private fun handleRotate() {
        val degrees = StreamStateRepository.rotate90()
        showToast("Rotated to $degrees°")
    }

    private fun handleToggleScale() {
        val next = StreamStateRepository.toggleScaleMode()
        val label = if (next == ScaleMode.FILL) "Fill screen" else "Fit screen"
        showToast(label)
    }

    private fun handleVoiceCommand() {
        val granted = ContextCompat.checkSelfPermission(
            carContext,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            showToast("Grant mic permission on phone")
            openPhoneForVoicePermission()
            return
        }

        showToast("Listening… say Start, Cast, Stop, Rotate, Fit, or Fill")
        val runner = voiceRunner ?: VoiceCommandRunner(
            context = carContext,
            onResult = { transcript, command -> applyVoiceCommand(transcript, command) },
            onError = { error -> showToast(error) }
        ).also { voiceRunner = it }
        runner.startListening()
    }

    private fun applyVoiceCommand(transcript: String, command: VoiceCommand) {
        StreamStateRepository.setLastVoiceTranscript(transcript)
        when (command) {
            is VoiceCommand.Start -> {
                val targetMode = command.mode ?: StreamStateRepository.state.value.captureMode
                StreamStateRepository.setCaptureMode(targetMode)
                openPhoneToStart(targetMode)
            }
            VoiceCommand.Stop -> {
                MirrorCaptureService.stop(carContext)
                showToast("Stream stopped")
            }
            is VoiceCommand.SetMode -> {
                StreamStateRepository.setCaptureMode(command.mode)
                val label = if (command.mode == CaptureMode.APP_CAST) "Cast app mode" else "Mirror screen mode"
                showToast(label)
            }
            VoiceCommand.ToggleMode -> handleToggleMode(StreamStateRepository.state.value.isStreaming)
            VoiceCommand.Rotate -> handleRotate()
            is VoiceCommand.SetScale -> {
                StreamStateRepository.setScaleMode(command.scaleMode)
                showToast(if (command.scaleMode == ScaleMode.FILL) "Fill screen" else "Fit screen")
            }
            VoiceCommand.ToggleScale -> handleToggleScale()
            VoiceCommand.Unknown -> showToast("Unknown command: \"$transcript\"")
        }
    }

    private fun openPhoneToStart(mode: CaptureMode) {
        if (StreamStateRepository.state.value.isPausedBySafety) {
            showToast("Vehicle moving — park or disable parked-only toggle on phone")
            return
        }
        val intent = Intent(carContext.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_REQUEST_START, true)
            putExtra(MirrorCaptureService.EXTRA_CAPTURE_MODE, mode.name)
        }
        val launched = launchOnPhoneDisplay(intent)
        showToast(
            if (launched) {
                "Approve screen capture on your phone"
            } else {
                "Open StreamYourPhone on your phone to start"
            }
        )
    }

    private fun openPhoneForVoicePermission() {
        val intent = Intent(carContext.applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_START_VOICE, true)
        }
        if (!launchOnPhoneDisplay(intent)) {
            showToast("Open StreamYourPhone on your phone to allow mic")
        }
    }

    private fun launchOnPhoneDisplay(intent: Intent): Boolean {
        val options = ActivityOptions.makeBasic()
            .setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            .toBundle()
        return try {
            carContext.applicationContext.startActivity(intent, options)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun showToast(message: String) {
        CarToast.makeText(carContext, message, CarToast.LENGTH_SHORT).show()
    }

    private fun icon(resId: Int): CarIcon =
        CarIcon.Builder(IconCompat.createWithResource(carContext, resId)).build()
}
