package com.streamyourphone.car

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarConnectionPolicyTest {

    @Test
    fun mapsConnectionTypesToHostStatus() {
        assertEquals(CarHostStatus.DISCONNECTED, CarHostStatus.fromConnectionType(null))
        assertEquals(CarHostStatus.DISCONNECTED, CarHostStatus.fromConnectionType(0))
        assertEquals(CarHostStatus.NATIVE, CarHostStatus.fromConnectionType(1))
        assertEquals(CarHostStatus.PROJECTED, CarHostStatus.fromConnectionType(2))
    }

    @Test
    fun autoStopsOnlyWhenDroppingFromConnectedWhileStreaming() {
        assertTrue(
            CarConnectionPolicy.shouldAutoStopOnTransition(
                previous = CarHostStatus.PROJECTED,
                next = CarHostStatus.DISCONNECTED,
                isStreaming = true
            )
        )
        assertTrue(
            CarConnectionPolicy.shouldAutoStopOnTransition(
                previous = CarHostStatus.NATIVE,
                next = CarHostStatus.DISCONNECTED,
                isStreaming = true
            )
        )
    }

    @Test
    fun doesNotAutoStopWhenStartingDisconnectedOrIdle() {
        assertFalse(
            CarConnectionPolicy.shouldAutoStopOnTransition(
                previous = CarHostStatus.DISCONNECTED,
                next = CarHostStatus.DISCONNECTED,
                isStreaming = true
            )
        )
        assertFalse(
            CarConnectionPolicy.shouldAutoStopOnTransition(
                previous = CarHostStatus.DISCONNECTED,
                next = CarHostStatus.PROJECTED,
                isStreaming = true
            )
        )
        assertFalse(
            CarConnectionPolicy.shouldAutoStopOnTransition(
                previous = CarHostStatus.PROJECTED,
                next = CarHostStatus.DISCONNECTED,
                isStreaming = false
            )
        )
    }
}
