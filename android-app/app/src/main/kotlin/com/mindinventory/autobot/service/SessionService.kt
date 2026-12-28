package com.mindinventory.autobot.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.mindinventory.autobot.AutobotApp
import com.mindinventory.autobot.R
import com.mindinventory.autobot.automation.adapters.AuthorizationPolicy
import com.mindinventory.autobot.automation.adapters.MoveGesture
import com.mindinventory.autobot.automation.adapters.ScreenGameAdapter
import com.mindinventory.autobot.automation.session.LogLevel
import com.mindinventory.autobot.automation.session.SessionConfig
import com.mindinventory.autobot.automation.session.SessionController
import com.mindinventory.autobot.automation.session.SessionState
import com.mindinventory.autobot.automation.session.SessionStatus
import com.mindinventory.autobot.core.engine.HybridEngine
import com.mindinventory.autobot.ui.MainActivity
import com.mindinventory.autobot.vision.classification.ColorCardReader
import com.mindinventory.autobot.vision.classification.ColorScreenClassifier
import com.mindinventory.autobot.vision.detection.DetectorProfile
import com.mindinventory.autobot.vision.detection.LatticeBoardDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch

/** Foreground service that owns the screen capture and runs one [SessionController] at a time. */
class SessionService : LifecycleService() {
    private val app get() = application as AutobotApp
    private var job: Job? = null
    private var controller: SessionController? = null
    private var capture: DeferredCapture? = null
    private var diagnostics: Diagnostics? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> controller?.pause()
            ACTION_RESUME -> controller?.resume()
            ACTION_STOP -> controller?.stop() ?: shutdown()
            ACTION_EMERGENCY_STOP -> emergencyStop()
            else -> Unit
        }
        if (job == null) stopSelf()
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (job != null) return
        // The foreground service must be running before the projection is obtained.
        startForeground(
            NOTIFICATION_ID,
            notification(SessionState.INITIALIZING, "Starting"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
        try {
            prepare(intent)
        } catch (e: Exception) {
            val message = "Could not start the session: ${e.message}"
            // Shown on the session screen as well as logged.
            SessionBus.status.value = SessionStatus(state = SessionState.STOPPED, detail = message)
            job = lifecycleScope.launch { app.repository.event("startup", LogLevel.ERROR, message) }
                .also { it.invokeOnCompletion { Handler(Looper.getMainLooper()).post(::shutdown) } }
        }
    }

    private fun prepare(intent: Intent) {
        val settings = app.settings
        val gestures = checkNotNull(AutobotAccessibilityService.instance.value) { "Accessibility service is off" }
        val policy = AuthorizationPolicy(settings.targetPackage, settings.authorized)
        check(policy.acknowledged && policy.packageName.isNotBlank() && policy.packageName != packageName) {
            "No authorized target app"
        }
        check(app.visionReady) { "Image recognition library is not loaded" }
        val resultData = checkNotNull(consentData(intent)) { "No screen capture consent" }
        val projection = checkNotNull(
            getSystemService(MediaProjectionManager::class.java)
                .getMediaProjection(intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED), resultData),
        ) { "Screen capture was not granted" }

        // The first frame is requested only when the target app is in front, so the size and rotation
        // baseline is the game's, not this app's.
        val screen = DeferredCapture(projection) {
            val size = displaySize()
            Handler(Looper.getMainLooper()).post { watchDisplay(size) }
            ScreenCapture(projection, size.width, size.height, size.densityDpi, ::requestStop)
        }
        capture = screen

        // The user needs time to open a match by hand, and nothing is sent while waiting.
        val config = SessionConfig(
            maxRuntimeMillis = settings.maxRuntimeMillis(),
            // Between matches the user may read menus or watch adverts; the time limit still applies.
            unknownTimeoutMillis = 60 * 60_000L,
            waitTimeoutMillis = 60 * 60_000L,
            // A tap sent just as the turn begins can be ignored by the game. Look again soon enough
            // to play it before the turn ends.
            confirmTimeoutMillis = 2_500,
            idlePollMillis = 500,
            stayForNextMatch = true,
            // The game gives only a few seconds for a turn.
            pollMillis = 150,
            searchMillis = 1_500,
            decisiveSearchMillis = 2_500,
            useCards = settings.useCards,
            boardsBeforeLast = setOf(2, 4),
            acceptChangedBoardAfter = 3,
            toleratedUnconfirmed = 8,
            // Animations can make a few last-second checks fail in a row.
            maxRetries = 6,
        )
        val notes = Diagnostics(this).also { diagnostics = it }
        notes.note("Session starting, limit ${config.maxRuntimeMillis / 60_000} min, cards ${config.useCards}")
        val moveGesture = if (settings.dragGesture) MoveGesture.DRAG_BETWEEN_DOTS else MoveGesture.TAP_EDGE
        // Built on the main thread so that the controls have a controller from the first moment.
        val session = SessionController(
            adapter = ScreenGameAdapter(
                frames = screen,
                classifier = notes.watching(ColorScreenClassifier()),
                detector = notes.watching(
                    LatticeBoardDetector(DetectorProfile.THREE_HUNDRED_MIND), config.minConfidence,
                ),
                gestures = gestures,
                policy = policy,
                moveGesture = moveGesture,
                minConfidence = config.minConfidence,
                cards = notes.watching(ColorCardReader()),
            ),
            engine = HybridEngine(threads = SEARCH_THREADS),
            config = config,
            safety = AndroidSafetyMonitor(this),
            log = app.repository,
        )
        controller = session
        getSystemService(NotificationManager::class.java).cancel(STOPPED_ID)
        // Without a cable the phone would otherwise slow this process down behind the game.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "autobot:session")
            .apply { acquire(config.maxRuntimeMillis + 60_000) }

        SessionBus.status.value = session.status.value
        SessionBus.running.value = true
        SessionBus.stop = ::requestStop
        SessionBus.emergencyStop = { Handler(Looper.getMainLooper()).post(::emergencyStop) }

        job = lifecycleScope.launch(Dispatchers.Default) {
            val updates = launch {
                session.status.collect { SessionBus.status.value = it }
            }
            val notifications = launch {
                session.status.distinctUntilChangedBy { it.state to it.detail }.collect {
                    notes.note("${it.state}: ${it.detail} (moves ${it.movesMade}, errors ${it.errors})")
                    if (it.detail.startsWith("Using card")) notes.keepCardPictures()
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, notification(it.state, it.detail))
                }
            }
            try {
                session.run()
            } finally {
                updates.cancel()
                notifications.cancel()
                SessionBus.status.value = session.status.value
                notes.note("Stopped: ${session.status.value.detail}")
                showStopped(session.status.value.detail)
            }
        }.also { it.invokeOnCompletion { Handler(Looper.getMainLooper()).post(::shutdown) } }
    }

    @Suppress("DEPRECATION")
    private fun consentData(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else intent.getParcelableExtra(EXTRA_RESULT_DATA)

    private data class Size(val width: Int, val height: Int, val densityDpi: Int, val rotation: Int)

    @Suppress("DEPRECATION")
    private fun displaySize(): Size {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics().also { display.getRealMetrics(it) }
        return Size(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, display.rotation)
    }

    /** Coordinates read from the old layout would be wrong after a rotation or resize, so stop. */
    private fun watchDisplay(initial: Size) {
        if (capture == null || displayListener != null) return
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY && displaySize() != initial) {
                    // Drop the capture at once, so no further frame can lead to a gesture.
                    capture?.close()
                    requestStop("Screen size or rotation changed")
                }
            }
        }
        displayListener = listener
        getSystemService(DisplayManager::class.java).registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun requestStop(reason: String) {
        controller?.stop(reason)
    }

    private fun emergencyStop() {
        val session = controller
        if (session == null) {
            shutdown()
        } else {
            capture?.close()
            session.emergencyStop()
        }
    }

    private fun shutdown() {
        SessionBus.stop = null
        SessionBus.emergencyStop = null
        SessionBus.running.value = false
        displayListener?.let { getSystemService(DisplayManager::class.java).unregisterDisplayListener(it) }
        displayListener = null
        capture?.close()
        capture = null
        controller = null
        diagnostics?.close()
        diagnostics = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        job = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        controller?.emergencyStop()
        shutdown()
        super.onDestroy()
    }

    /** Says why the session ended; the running notification disappears with the service. */
    private fun showStopped(reason: String) {
        if (reason == "Emergency stop" || reason == "Stopped by user") return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(STOPPED_CHANNEL, "Autobot stopped", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(
            STOPPED_ID,
            Notification.Builder(this, STOPPED_CHANNEL)
                .setSmallIcon(R.drawable.ic_autobot)
                .setContentTitle("Autobot stopped. Open it and press START")
                .setContentText(reason)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    private fun notification(state: SessionState, detail: String): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Running session", NotificationManager.IMPORTANCE_LOW),
        )
        fun action(title: String, action: String): Notification.Action {
            val pending = PendingIntent.getService(
                this, action.hashCode(), Intent(this, SessionService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(null, title, pending).build()
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_autobot)
            .setContentTitle("Autobot: ${state.name}")
            .setContentText(detail)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                if (state == SessionState.PAUSED) action("Resume", ACTION_RESUME) else action("Pause", ACTION_PAUSE),
            )
            .addAction(action("Emergency stop", ACTION_EMERGENCY_STOP))
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        return builder.build()
    }

    companion object {
        /** The phone has eight cores, of which the game needs some. */
        private const val SEARCH_THREADS = 4
        private const val CHANNEL = "session"
        private const val NOTIFICATION_ID = 1
        private const val STOPPED_CHANNEL = "stopped"
        private const val STOPPED_ID = 2
        private const val ACTION_START = "start"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_STOP = "stop"
        private const val ACTION_EMERGENCY_STOP = "emergencyStop"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "resultData"

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            context.startForegroundService(
                Intent(context, SessionService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_RESULT_DATA, resultData),
            )
        }

        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)
        fun stop(context: Context) = send(context, ACTION_STOP)
        fun emergencyStop(context: Context) = send(context, ACTION_EMERGENCY_STOP)

        private fun send(context: Context, action: String) {
            context.startService(Intent(context, SessionService::class.java).setAction(action))
        }
    }
}
