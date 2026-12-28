package com.mindinventory.autobot.service

import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import com.mindinventory.autobot.automation.adapters.FrameSource
import com.mindinventory.autobot.core.models.ArgbImage

/**
 * Mirrors the display into an ImageReader. The newest image is held, so a screen that has stopped
 * changing can still be read. [onLost] is called if capture ends or no longer matches the display.
 */
class ScreenCapture(
    private val projection: MediaProjection,
    private val width: Int,
    private val height: Int,
    densityDpi: Int,
    onLost: (String) -> Unit,
) : FrameSource, AutoCloseable {
    private val thread = HandlerThread("screen-capture").apply { start() }
    private val handler = Handler(thread.looper)
    private val lock = Any()
    private var latest: Image? = null
    private var closed = false
    // Three: one held, and two for acquireLatestImage to work with.
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
    private var display: VirtualDisplay? = null

    private val callback = object : MediaProjection.Callback() {
        override fun onStop() {
            close()
            onLost("Screen capture was stopped")
        }

        override fun onCapturedContentResize(newWidth: Int, newHeight: Int) {
            if (Build.VERSION.SDK_INT >= 34 && (newWidth != width || newHeight != height)) {
                close()
                onLost("Captured screen size changed")
            }
        }
    }

    init {
        reader.setOnImageAvailableListener({ source ->
            synchronized(lock) {
                if (closed) return@synchronized
                val next = source.acquireLatestImage() ?: return@synchronized
                latest?.close()
                latest = next
            }
        }, handler)
        // Android 14+ requires the callback before the single allowed createVirtualDisplay call.
        projection.registerCallback(callback, handler)
        try {
            display = projection.createVirtualDisplay(
                "autobot", width, height, densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.surface, null, handler,
            )
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override suspend fun capture(): ArgbImage? = synchronized(lock) {
        val image = latest
        if (closed || image == null) return null
        val plane = image.planes[0]
        ArgbImage(width, height, rgbaToArgb(plane.buffer, width, height, plane.rowStride, plane.pixelStride))
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
            latest?.close()
            latest = null
        }
        projection.unregisterCallback(callback)
        display?.release()
        projection.stop()
        reader.close()
        thread.quitSafely()
    }
}
