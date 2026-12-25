package com.streamyourphone.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import kotlin.math.abs
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.car.app.connection.CarConnection
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.streamyourphone.R
import com.streamyourphone.capture.CaptureMode
import com.streamyourphone.capture.MirrorCaptureService
import com.streamyourphone.capture.ScaleMode
import com.streamyourphone.capture.StreamState
import com.streamyourphone.capture.StreamStateRepository
import com.streamyourphone.car.CarHostStatus
import com.streamyourphone.control.VoiceCommand
import com.streamyourphone.control.VoiceCommandHandler
import com.streamyourphone.control.VoiceCommandRunner
import com.streamyourphone.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var projectionManager: MediaProjectionManager
    private var voiceRunner: VoiceCommandRunner? = null
    private var pendingCaptureMode: CaptureMode = CaptureMode.FULL_MIRROR
    private var updatingRadioGroup = false
    private var updatingSafetySwitch = false

    private val captureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, MirrorCaptureService::class.java).apply {
                action = MirrorCaptureService.ACTION_START
                putExtra(MirrorCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MirrorCaptureService.EXTRA_RESULT_DATA, result.data)
                putExtra(MirrorCaptureService.EXTRA_CAPTURE_MODE, pendingCaptureMode.name)
            }
            ContextCompat.startForegroundService(this, serviceIntent)
        } else {
            StreamStateRepository.setStreaming(false, "Screen capture cancelled")
            Toast.makeText(this, "Screen capture permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Proceed regardless — foreground service still runs, though notification may be hidden.
        launchMediaProjectionPrompt(pendingCaptureMode)
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startVoiceListening()
        } else {
            Toast.makeText(this, "Microphone permission is required for voice commands", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        setupControls()
        observeCarConnection()
        observeState()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        voiceRunner?.stop()
        voiceRunner = null
        super.onDestroy()
    }

    private fun setupControls() {
        binding.modeRadioGroup.setOnCheckedChangeListener { _, checkedId ->
            if (updatingRadioGroup) return@setOnCheckedChangeListener
            val selected = if (checkedId == R.id.radioCastMode) {
                CaptureMode.APP_CAST
            } else {
                CaptureMode.FULL_MIRROR
            }
            StreamStateRepository.setCaptureMode(selected)
        }

        binding.toggleStreamButton.setOnClickListener {
            val state = StreamStateRepository.state.value
            if (state.isStreaming) {
                MirrorCaptureService.stop(this)
            } else {
                requestStartCapture(state.captureMode)
            }
        }

        binding.rotateButton.setOnClickListener {
            val degrees = StreamStateRepository.rotate90()
            Toast.makeText(this, "Rotated to $degrees°", Toast.LENGTH_SHORT).show()
        }

        binding.scaleButton.setOnClickListener {
            StreamStateRepository.toggleScaleMode()
        }

        binding.voiceButton.setOnClickListener {
            requestVoiceCommand()
        }

        binding.parkedOnlySwitch.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSafetySwitch) return@setOnCheckedChangeListener
            StreamStateRepository.setParkedOnlyEnabled(isChecked)
        }
    }

    private fun observeCarConnection() {
        CarConnection(this).type.observe(this) { type ->
            val status = CarHostStatus.fromConnectionType(type)
            val shouldStop = StreamStateRepository.setCarHostStatus(status)
            if (shouldStop) {
                MirrorCaptureService.stop(this)
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                StreamStateRepository.state.collect { renderState(it) }
            }
        }
    }

    private fun renderState(state: StreamState) {
        binding.statusText.text = when {
            state.isStreaming && state.isPausedBySafety -> "Paused by parked-only safety guard"
            state.statusMessage != null -> state.statusMessage
            state.isStreaming && state.captureMode == CaptureMode.APP_CAST ->
                getString(R.string.status_active_cast)
            state.isStreaming -> getString(R.string.status_active_mirror)
            else -> getString(R.string.status_idle)
        }

        binding.carConnectionText.text = when {
            state.isCarSurfaceConnected ->
                "${getString(R.string.status_car_connected)} (${state.carSurfaceWidth}×${state.carSurfaceHeight})"
            state.carHostStatus == CarHostStatus.PROJECTED ->
                getString(R.string.status_car_host_open_app)
            state.carHostStatus == CarHostStatus.NATIVE ->
                getString(R.string.status_car_native_open_app)
            else -> getString(R.string.status_car_disconnected)
        }

        updatingRadioGroup = true
        binding.modeRadioGroup.check(
            if (state.captureMode == CaptureMode.APP_CAST) {
                R.id.radioCastMode
            } else {
                R.id.radioMirrorMode
            }
        )
        updatingRadioGroup = false

        binding.toggleStreamButton.text = getString(
            if (state.isStreaming) R.string.action_stop else R.string.action_start
        )
        binding.toggleStreamButton.setBackgroundColor(
            ContextCompat.getColor(
                this,
                if (state.isStreaming) R.color.stop_red else R.color.primary_accent
            )
        )

        binding.scaleButton.text = getString(
            if (state.scaleMode == ScaleMode.FILL) R.string.action_scale_fill else R.string.action_scale_fit
        )

        binding.lastVoiceText.text = state.lastVoiceTranscript?.let {
            "Last voice command: \"$it\""
        }.orEmpty()

        updatingSafetySwitch = true
        binding.parkedOnlySwitch.isChecked = state.parkedOnlyEnabled
        updatingSafetySwitch = false

        val speedMps = state.currentSpeedMps
        binding.safetyGuardStatusText.text = when {
            !state.parkedOnlyEnabled -> getString(R.string.safety_guard_off)
            speedMps == null -> getString(R.string.safety_guard_waiting)
            state.isPausedBySafety -> getString(R.string.safety_guard_moving, abs(speedMps) * 3.6f)
            else -> getString(R.string.safety_guard_parked)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        // Google Assistant App Actions / shortcuts deep link
        val uri = intent.data
        if (uri != null && uri.scheme == "streamyourphone" && uri.host == "command") {
            val feature = uri.lastPathSegment
            val cmd = VoiceCommandHandler.parseShortcutFeature(feature)
            applyCommand(feature.orEmpty(), cmd)
            intent.data = null
            return
        }

        if (intent.getBooleanExtra(EXTRA_REQUEST_START, false)) {
            val modeName = intent.getStringExtra(MirrorCaptureService.EXTRA_CAPTURE_MODE)
            val mode = modeName?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
                ?: StreamStateRepository.state.value.captureMode
            intent.removeExtra(EXTRA_REQUEST_START)
            requestStartCapture(mode)
        }

        if (intent.getBooleanExtra(EXTRA_START_VOICE, false)) {
            intent.removeExtra(EXTRA_START_VOICE)
            requestVoiceCommand()
        }
    }

    private fun requestStartCapture(mode: CaptureMode) {
        if (StreamStateRepository.state.value.isPausedBySafety) {
            Toast.makeText(
                this,
                "Vehicle is moving — park or disable the parked-only safety guard",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        pendingCaptureMode = mode
        StreamStateRepository.setCaptureMode(mode)

        if (!StreamStateRepository.state.value.carHostStatus.isConnected &&
            !StreamStateRepository.state.value.isCarSurfaceConnected
        ) {
            Toast.makeText(
                this,
                "Android Auto not connected — open StreamYourPhone on the car display once connected",
                Toast.LENGTH_LONG
            ).show()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val notifGranted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!notifGranted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        launchMediaProjectionPrompt(mode)
    }

    private fun launchMediaProjectionPrompt(mode: CaptureMode) {
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val config = when (mode) {
                CaptureMode.APP_CAST -> MediaProjectionConfig.createConfigForUserChoice()
                CaptureMode.FULL_MIRROR -> MediaProjectionConfig.createConfigForDefaultDisplay()
            }
            projectionManager.createScreenCaptureIntent(config)
        } else {
            projectionManager.createScreenCaptureIntent()
        }
        captureLauncher.launch(captureIntent)
    }

    private fun requestVoiceCommand() {
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startVoiceListening()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startVoiceListening() {
        Toast.makeText(this, "Listening… say Start, Cast, Stop, Rotate, Fit, or Fill", Toast.LENGTH_SHORT).show()
        val runner = voiceRunner ?: VoiceCommandRunner(
            context = this,
            onResult = { transcript, command -> applyCommand(transcript, command) },
            onError = { message -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
        ).also { voiceRunner = it }
        runner.startListening()
    }

    private fun applyCommand(transcript: String, command: VoiceCommand) {
        StreamStateRepository.setLastVoiceTranscript(transcript)
        when (command) {
            is VoiceCommand.Start -> requestStartCapture(
                command.mode ?: StreamStateRepository.state.value.captureMode
            )
            VoiceCommand.Stop -> MirrorCaptureService.stop(this)
            is VoiceCommand.SetMode -> StreamStateRepository.setCaptureMode(command.mode)
            VoiceCommand.ToggleMode -> StreamStateRepository.toggleCaptureMode()
            VoiceCommand.Rotate -> {
                val deg = StreamStateRepository.rotate90()
                Toast.makeText(this, "Rotated to $deg°", Toast.LENGTH_SHORT).show()
            }
            is VoiceCommand.SetScale -> StreamStateRepository.setScaleMode(command.scaleMode)
            VoiceCommand.ToggleScale -> StreamStateRepository.toggleScaleMode()
            VoiceCommand.Unknown -> {
                Toast.makeText(this, "Unknown command: \"$transcript\"", Toast.LENGTH_SHORT).show()
            }
        }
    }

    companion object {
        const val EXTRA_REQUEST_START = "extra_request_start"
        const val EXTRA_START_VOICE = "extra_start_voice"
    }
}
