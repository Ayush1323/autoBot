package com.mindinventory.autobot.service

import android.media.projection.MediaProjection
import com.mindinventory.autobot.automation.adapters.FrameSource
import com.mindinventory.autobot.core.models.ArgbImage

/** Creates the real capture on the first request. */
class DeferredCapture(
    private val projection: MediaProjection,
    private val create: () -> ScreenCapture,
) : FrameSource, AutoCloseable {
    private var real: ScreenCapture? = null
    private var closed = false

    override suspend fun capture(): ArgbImage? {
        val target = synchronized(this) { if (closed) null else real ?: create().also { real = it } }
        return target?.capture()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        real?.close() ?: projection.stop()
    }
}
