package com.mindinventory.autobot.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.mindinventory.autobot.automation.adapters.GestureDriver
import com.mindinventory.autobot.core.models.PixelPoint
import kotlin.coroutines.resume
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Sends the session's gestures. It reads nothing from other apps except the active window's package name. */
class AutobotAccessibilityService : AccessibilityService(), GestureDriver {

    override fun onServiceConnected() {
        instanceFlow.value = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        return false
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }

    private fun disconnected() {
        if (instanceFlow.value !== this) return
        instanceFlow.value = null
        SessionBus.stop?.invoke("Accessibility service was turned off")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val emergencyStop = SessionBus.emergencyStop
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN || emergencyStop == null) return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) emergencyStop()
        return true
    }

    /**
     * The app that fills the screen. A chat bubble, side panel or heads-up notification can be the
     * active window while the game is still in front, so small and system windows are passed over.
     */
    override fun foregroundPackage(): String? {
        val screen = resources.displayMetrics.let { it.widthPixels.toLong() * it.heightPixels }
        val area = Rect()
        val top = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstOrNull { window ->
                window.getBoundsInScreen(area)
                area.width().toLong() * area.height() >= screen * 7 / 10
            }
        return (if (top != null) top.root else rootInActiveWindow)?.packageName?.toString()
    }

    override suspend fun tap(point: PixelPoint): Boolean =
        gesture(Path().apply { moveTo(point.x, point.y) }, TAP_MILLIS)

    override suspend fun drag(from: PixelPoint, to: PixelPoint): Boolean =
        gesture(Path().apply { moveTo(from.x, from.y); lineTo(to.x, to.y) }, DRAG_MILLIS)

    private suspend fun gesture(path: Path, millis: Long): Boolean {
        // A stopped session must not send another gesture.
        currentCoroutineContext().ensureActive()
        val description = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, millis))
            .build()
        // A torn-down service may never call back; do not let the session hang on it.
        return withTimeoutOrNull(millis + CALLBACK_TIMEOUT_MILLIS) { dispatch(description) } ?: false
    }

    private suspend fun dispatch(description: GestureDescription): Boolean =
        suspendCancellableCoroutine { continuation ->
            val callback = object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = continuation.resume(true)
                override fun onCancelled(gestureDescription: GestureDescription?) = continuation.resume(false)
            }
            if (!dispatchGesture(description, callback, null)) continuation.resume(false)
        }

    companion object {
        private const val TAP_MILLIS = 50L
        private const val CALLBACK_TIMEOUT_MILLIS = 3_000L
        private const val DRAG_MILLIS = 250L

        private val instanceFlow = MutableStateFlow<AutobotAccessibilityService?>(null)

        /** The connected service, or null while it is not enabled. */
        val instance: StateFlow<AutobotAccessibilityService?> = instanceFlow.asStateFlow()
    }
}
