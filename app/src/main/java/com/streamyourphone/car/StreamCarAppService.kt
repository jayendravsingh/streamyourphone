package com.streamyourphone.car

import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/**
 * Android Auto entry point declared in AndroidManifest.xml.
 *
 * Uses ALLOW_ALL_HOSTS_VALIDATOR for local DHU / developer testing.
 * Restrict to an explicit host allowlist before distributing beyond your own devices.
 */
class StreamCarAppService : CarAppService() {

    override fun createHostValidator(): HostValidator =
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = StreamSession()
}
