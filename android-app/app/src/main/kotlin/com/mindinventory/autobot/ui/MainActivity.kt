package com.mindinventory.autobot.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindinventory.autobot.feature.dashboard.DashboardScreen
import com.mindinventory.autobot.feature.session.Prompt
import com.mindinventory.autobot.feature.session.SessionActions
import com.mindinventory.autobot.feature.session.SessionScreen
import com.mindinventory.autobot.feature.session.SessionUiState
import com.mindinventory.autobot.feature.session.SetupStep
import com.mindinventory.autobot.service.SessionBus
import com.mindinventory.autobot.service.SessionService

/** Always white, whatever the phone's dark mode setting. */
private val WhiteTheme = lightColorScheme(
    primary = Color(0xFF4F46E5),
    onPrimary = Color.White,
    secondaryContainer = Color(0xFFE8E7FD),
    background = Color.White,
    surface = Color.White,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F7FB),
    surfaceContainer = Color(0xFFF5F5FA),
    surfaceContainerHigh = Color(0xFFF7F7FB),
    surfaceContainerHighest = Color(0xFFF2F2F7),
)

class MainActivity : ComponentActivity(), SessionActions {
    private val model: MainViewModel by viewModels()
    private var history by mutableStateOf(false)

    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.refresh()
        val data = result.data
        val game = model.launchIntent()
        if (result.resultCode != Activity.RESULT_OK || data == null) {
            model.message = "Screen capture was not allowed. Press START again and allow it."
        } else if (model.nextStep() != null || game == null) {
            model.message = "Something changed. Press START again."
        } else {
            model.message = null
            SessionService.start(this, result.resultCode, data)
            startActivity(game)
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        model.refresh()
        if (granted) start() else openNotificationSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent { MaterialTheme(colorScheme = WhiteTheme) { Content() } }
    }

    override fun onResume() {
        super.onResume()
        model.refresh()
    }

    @Composable
    private fun Content() {
        val running by SessionBus.running.collectAsStateWithLifecycle()
        val status by SessionBus.status.collectAsStateWithLifecycle()
        val stats by model.statistics.collectAsStateWithLifecycle()
        val log by model.log.collectAsStateWithLifecycle()
        Scaffold { padding ->
            val modifier = Modifier.padding(padding)
            if (history) {
                BackHandler { history = false }
                Column(modifier) {
                    TextButton({ history = false }) { Text("\u2190 Back") }
                    DashboardScreen(stats, log)
                }
            } else {
                SessionScreen(
                    SessionUiState(
                        running = running,
                        status = status,
                        gameName = model.gameName,
                        apps = model.apps,
                        prompt = model.prompt,
                        maxRuntimeMinutes = model.maxRuntimeMinutes,
                        dragGesture = model.dragGesture,
                        useCards = model.useCards,
                        message = model.message,
                    ),
                    this,
                    modifier,
                )
            }
        }
    }

    /** Asks for whatever is missing, one thing at a time; when nothing is, asks for screen capture. */
    override fun start() {
        model.refresh()
        model.prompt = Prompt.NONE
        model.message = null
        when (model.nextStep()) {
            SetupStep.VISION_FAILED -> model.message = "Screen reading does not work on this phone."
            SetupStep.CHOOSE_GAME -> model.prompt = Prompt.CHOOSE_GAME
            SetupStep.CONFIRM_RULES -> model.prompt = Prompt.RULES
            SetupStep.ALLOW_TAPPING -> model.prompt = Prompt.TAPPING
            SetupStep.ALLOW_NOTIFICATIONS -> requestNotifications()
            SetupStep.ALLOW_BACKGROUND -> requestBackground()
            null -> requestCapture()
        }
    }

    private fun requestCapture() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, so captured pixels and gesture coordinates are the same.
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        captureConsent.launch(intent)
    }

    override fun pause() = SessionService.pause(this)
    override fun resume() = SessionService.resume(this)
    override fun emergencyStop() = SessionService.emergencyStop(this)
    override fun show(prompt: Prompt) {
        model.prompt = prompt
    }
    override fun chooseGame(packageName: String) {
        model.updateTargetPackage(packageName)
        start()
    }
    override fun acceptRules() {
        model.acceptRules()
        start()
    }
    override fun setMaxRuntimeMinutes(value: String) = model.updateMaxRuntime(value)
    override fun setDragGesture(value: Boolean) = model.updateDragGesture(value)
    override fun setUseCards(value: Boolean) = model.updateUseCards(value)
    override fun openHistory() {
        history = true
    }

    override fun openAccessibilitySettings() {
        model.prompt = Prompt.NONE
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private val backgroundPermission =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { start() }

    private fun requestBackground() {
        model.backgroundAsked()
        try {
            backgroundPermission.launch(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            )
        } catch (_: ActivityNotFoundException) {
            start()
        }
    }

    private fun openNotificationSettings() {
        model.message = "Turn on notifications, come back and press START."
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }
}
