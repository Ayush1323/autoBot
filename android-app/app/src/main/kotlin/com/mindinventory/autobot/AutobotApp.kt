package com.mindinventory.autobot

import android.app.Application
import com.mindinventory.autobot.data.repositories.SessionRepository
import org.opencv.android.OpenCVLoader

class AutobotApp : Application() {
    val repository by lazy { SessionRepository.create(this) }
    val settings by lazy { Settings(this) }

    var visionReady = false
        private set

    override fun onCreate() {
        super.onCreate()
        visionReady = OpenCVLoader.initLocal()
    }
}
