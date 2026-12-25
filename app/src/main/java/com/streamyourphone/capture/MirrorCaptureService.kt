package com.streamyourphone.capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.WindowManager
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.Observer
import com.streamyourphone.R
import com.streamyourphone.car.CarHostStatus
import com.streamyourphone.ui.MainActivity

/**
 * Foreground service owning the active MediaProjection and VirtualDisplay.
 *
 * Complies with Android 14+ (API 34+) rules:
 * - Calls ServiceCompat.startForeground with FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
 *   before invoking getMediaProjection().
 * - Registers MediaProjection.Callback before createVirtualDisplay().
 * - Never caches or reuses consent tokens after stopping.
 */
class MirrorCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var captureMode: CaptureMode = CaptureMode.FULL_MIRROR
    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var captureDpi: Int = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private var displayListenerRegistered = false
    private var carConnection: CarConnection? = null
    private val carConnectionObserver = Observer<Int> { type ->
        val status = CarHostStatus.fromConnectionType(type)
        val shouldStop = StreamStateRepository.setCarHostStatus(status)
        if (shouldStop && mediaProjection != null) {
            Log.d(TAG, "Android Auto disconnected — stopping active capture")
            stopCaptureAndSelf("Android Auto disconnected")
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            if (mediaProjection == null || captureMode != CaptureMode.FULL_MIRROR) return
            val (w, h, dpi) = readDisplayMetrics()
            resizeCapture(w, h, dpi, reason = "displayChanged")
        }
    }

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCaptureAndSelf("Screen sharing ended")
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) {
                resizeCapture(width, height, captureDpi, reason = "capturedContentResize")
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        val conn = CarConnection(this)
        carConnection = conn
        conn.type.observeForever(carConnectionObserver)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> stopCaptureAndSelf("Stopped")
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mediaProjection == null || captureMode != CaptureMode.FULL_MIRROR) return
        val (w, h, dpi) = readDisplayMetrics()
        resizeCapture(w, h, dpi, reason = "configChanged")
    }

    override fun onDestroy() {
        carConnection?.type?.removeObserver(carConnectionObserver)
        carConnection = null
        teardownProjection()
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }
        val modeName = intent.getStringExtra(EXTRA_CAPTURE_MODE)
        val mode = modeName?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
            ?: StreamStateRepository.state.value.captureMode

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopSelf()
            return
        }

        captureMode = mode
        StreamStateRepository.setCaptureMode(mode)

        // Must enter foreground with mediaProjection type BEFORE getMediaProjection().
        val notification = buildNotification(mode)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        teardownProjection()

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            stopCaptureAndSelf("Unable to start MediaProjection")
            return
        }
        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val (width, height, dpi) = readDisplayMetrics()
        captureWidth = width
        captureHeight = height
        captureDpi = dpi
        registerDisplayListener()

        StreamStateRepository.frameRenderer.acquireInputSurface(width, height) { surface ->
            mainHandler.post {
                val activeProjection = mediaProjection ?: return@post
                virtualDisplay = activeProjection.createVirtualDisplay(
                    VIRTUAL_DISPLAY_NAME,
                    captureWidth,
                    captureHeight,
                    captureDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface,
                    null,
                    mainHandler
                )
                val statusMsg = if (mode == CaptureMode.APP_CAST) {
                    getString(R.string.status_active_cast)
                } else {
                    getString(R.string.status_active_mirror)
                }
                StreamStateRepository.setStreaming(true, statusMsg)
            }
        }
    }

    private fun stopCaptureAndSelf(reason: String) {
        teardownProjection()
        StreamStateRepository.setStreaming(false, reason)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun resizeCapture(width: Int, height: Int, dpi: Int, reason: String) {
        if (width <= 0 || height <= 0) return
        if (width == captureWidth && height == captureHeight && dpi == captureDpi) return
        Log.d(TAG, "Resizing capture ($reason): ${captureWidth}x$captureHeight -> ${width}x$height @ ${dpi}dpi")
        captureWidth = width
        captureHeight = height
        captureDpi = dpi
        virtualDisplay?.resize(width, height, dpi)
        StreamStateRepository.frameRenderer.setSourceSize(width, height)
    }

    private fun registerDisplayListener() {
        if (displayListenerRegistered) return
        val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayManager.registerDisplayListener(displayListener, mainHandler)
        displayListenerRegistered = true
    }

    private fun unregisterDisplayListener() {
        if (!displayListenerRegistered) return
        val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        runCatching { displayManager.unregisterDisplayListener(displayListener) }
        displayListenerRegistered = false
    }

    private fun teardownProjection() {
        unregisterDisplayListener()
        virtualDisplay?.release()
        virtualDisplay = null
        mediaProjection?.let { projection ->
            runCatching { projection.unregisterCallback(projectionCallback) }
            runCatching { projection.stop() }
        }
        mediaProjection = null
        StreamStateRepository.frameRenderer.releaseInputSurface()
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        val dpi = resources.displayMetrics.densityDpi
        if (display != null) {
            val mode = display.mode
            val physW = mode.physicalWidth
            val physH = mode.physicalHeight
            val rotated = display.rotation == Surface.ROTATION_90 ||
                display.rotation == Surface.ROTATION_270
            val w = if (rotated) physH else physW
            val h = if (rotated) physW else physH
            if (w > 0 && h > 0) {
                return Triple(w, h, dpi)
            }
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Triple(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1), dpi)
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            Triple(metrics.widthPixels.coerceAtLeast(1), metrics.heightPixels.coerceAtLeast(1), metrics.densityDpi)
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(mode: CaptureMode): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MirrorCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = if (mode == CaptureMode.APP_CAST) {
            getString(R.string.notification_title_casting)
        } else {
            getString(R.string.notification_title_mirroring)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle(title)
            .setContentText(getString(R.string.notification_text_active))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(R.drawable.ic_stop, getString(R.string.action_stop), stopIntent)
            .build()
    }

    companion object {
        private const val TAG = "MirrorCaptureService"
        const val ACTION_START = "com.streamyourphone.action.START_CAPTURE"
        const val ACTION_STOP = "com.streamyourphone.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_CAPTURE_MODE = "extra_capture_mode"

        private const val CHANNEL_ID = "stream_capture_channel"
        private const val NOTIFICATION_ID = 1001
        private const val VIRTUAL_DISPLAY_NAME = "StreamYourPhoneDisplay"

        fun stop(context: Context) {
            val intent = Intent(context, MirrorCaptureService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
