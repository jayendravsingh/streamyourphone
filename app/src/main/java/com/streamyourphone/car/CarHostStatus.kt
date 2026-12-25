package com.streamyourphone.car

import androidx.car.app.connection.CarConnection

enum class CarHostStatus {
    DISCONNECTED,
    PROJECTED,
    NATIVE;

    val isConnected: Boolean get() = this != DISCONNECTED

    companion object {
        fun fromConnectionType(type: Int?): CarHostStatus = when (type) {
            CarConnection.CONNECTION_TYPE_PROJECTION -> PROJECTED
            CarConnection.CONNECTION_TYPE_NATIVE -> NATIVE
            else -> DISCONNECTED
        }
    }
}

/**
 * Pure Kotlin lifecycle policy for Android Auto host connections.
 */
object CarConnectionPolicy {
    /**
     * Only auto-stops when an active streaming session transitions from a connected
     * car host to [CarHostStatus.DISCONNECTED], so starting capture before plugging
     * into the car remains supported.
     */
    fun shouldAutoStopOnTransition(
        previous: CarHostStatus,
        next: CarHostStatus,
        isStreaming: Boolean
    ): Boolean = isStreaming && previous.isConnected && !next.isConnected
}
