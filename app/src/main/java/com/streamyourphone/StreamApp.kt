package com.streamyourphone

import android.app.Application
import com.streamyourphone.capture.StreamStateRepository

class StreamApp : Application() {
    override fun onCreate() {
        super.onCreate()
        StreamStateRepository.init(this)
    }
}
