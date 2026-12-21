package com.streamyourphone.safety

import android.content.Context
import android.content.pm.PackageManager
import androidx.car.app.CarContext
import androidx.car.app.hardware.CarHardwareManager
import androidx.car.app.hardware.common.CarValue
import androidx.car.app.hardware.common.OnCarDataAvailableListener
import androidx.car.app.hardware.info.CarInfo
import androidx.car.app.hardware.info.Speed
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.content.ContextCompat
import com.streamyourphone.capture.StreamStateRepository
import kotlin.math.abs

/**
 * Pure Kotlin policy rules for the parked-only safety guard.
 */
object DrivingSafetyPolicy {
    /** Tolerance for GPS/wheel-speed jitter while stationary (~1.8 km/h). */
    const val PARKED_SPEED_THRESHOLD_MPS = 0.5f

    fun isMoving(speedMps: Float?): Boolean =
        speedMps != null && abs(speedMps) > PARKED_SPEED_THRESHOLD_MPS

    fun shouldPauseProjection(parkedOnlyEnabled: Boolean, speedMps: Float?): Boolean =
        parkedOnlyEnabled && isMoving(speedMps)
}

/**
 * Monitors vehicle speed via [CarHardwareManager] when supported (Car API 3+
 * and `com.google.android.gms.permission.CAR_SPEED` granted), updating
 * [StreamStateRepository] so the stream pauses automatically while moving
 * whenever the in-app parked-only toggle is enabled.
 */
class DrivingSafetyMonitor(
    private val carContext: CarContext
) {
    private var carInfo: CarInfo? = null
    private var registered = false
    private var permissionRequested = false

    private val speedListener = OnCarDataAvailableListener<Speed> { speedData ->
        val raw = speedData.rawSpeedMetersPerSecond
        val speedValue = if (raw.status == CarValue.STATUS_SUCCESS) {
            raw.value
        } else {
            null
        }
        StreamStateRepository.updateVehicleSpeed(speedValue)
    }

    fun start() {
        if (registered) return
        if (carContext.carAppApiLevel < CarAppApiLevels.LEVEL_3) {
            StreamStateRepository.updateVehicleSpeed(null)
            return
        }
        if (!hasSpeedPermission(carContext)) {
            StreamStateRepository.updateVehicleSpeed(null)
            if (!permissionRequested && StreamStateRepository.state.value.parkedOnlyEnabled) {
                permissionRequested = true
                runCatching {
                    carContext.requestPermissions(listOf(PERMISSION_CAR_SPEED)) { granted, _ ->
                        if (granted.contains(PERMISSION_CAR_SPEED)) {
                            start()
                        }
                    }
                }
            }
            return
        }

        try {
            val manager = carContext.getCarService(CarHardwareManager::class.java)
            val info = manager.carInfo
            info.addSpeedListener(ContextCompat.getMainExecutor(carContext), speedListener)
            carInfo = info
            registered = true
        } catch (_: SecurityException) {
            StreamStateRepository.updateVehicleSpeed(null)
        } catch (_: UnsupportedOperationException) {
            StreamStateRepository.updateVehicleSpeed(null)
        }
    }

    fun stop() {
        if (!registered) return
        try {
            carInfo?.removeSpeedListener(speedListener)
        } catch (_: RuntimeException) {
            // Head unit disconnected or unsupported during teardown.
        }
        carInfo = null
        registered = false
        StreamStateRepository.updateVehicleSpeed(null)
    }

    private fun hasSpeedPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, PERMISSION_CAR_SPEED) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        const val PERMISSION_CAR_SPEED = "com.google.android.gms.permission.CAR_SPEED"
    }
}
