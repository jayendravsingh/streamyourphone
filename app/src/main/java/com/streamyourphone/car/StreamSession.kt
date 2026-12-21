package com.streamyourphone.car

import android.content.Intent
import androidx.car.app.Screen
import androidx.car.app.Session

class StreamSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = MirrorScreen(carContext)
}
