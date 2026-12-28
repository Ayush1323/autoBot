package com.mindinventory.autobot.ui

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mindinventory.autobot.AutobotApp
import com.mindinventory.autobot.data.repositories.Statistics
import com.mindinventory.autobot.feature.session.InstalledApp
import com.mindinventory.autobot.feature.session.Prerequisites
import com.mindinventory.autobot.feature.session.Prompt
import com.mindinventory.autobot.feature.session.findGame
import com.mindinventory.autobot.feature.session.nextSetupStep
import com.mindinventory.autobot.service.AutobotAccessibilityService
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as AutobotApp

    val statistics = app.repository.statistics.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Statistics())
    val log = app.repository.recentLog().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var targetPackage by mutableStateOf(app.settings.targetPackage)
    var maxRuntimeMinutes by mutableStateOf(app.settings.maxRuntimeMinutes)
        private set
    var dragGesture by mutableStateOf(app.settings.dragGesture)
        private set
    var useCards by mutableStateOf(app.settings.useCards)
        private set
    var apps by mutableStateOf(emptyList<InstalledApp>())
        private set
    var prompt by mutableStateOf(Prompt.NONE)
    var message by mutableStateOf<String?>(null)

    val gameName: String? get() = apps.firstOrNull { it.packageName == targetPackage }?.name

    init {
        refresh()
    }

    /** Re-reads state that can change outside the app, and picks the game if it is obvious. */
    fun refresh() {
        apps = launchableApps()
        if (targetPackage.isBlank()) findGame(apps)?.let { updateTargetPackage(it.packageName) }
    }

    private fun launchableApps(): List<InstalledApp> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return app.packageManager.queryIntentActivities(launcher, 0)
            .map { InstalledApp(it.loadLabel(app.packageManager).toString(), it.activityInfo.packageName) }
            .filter { it.packageName != app.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.name.lowercase() }
    }

    fun launchIntent() = app.packageManager.getLaunchIntentForPackage(targetPackage)

    fun nextStep() = nextSetupStep(
        Prerequisites(
            targetPackage = targetPackage,
            ownPackage = app.packageName,
            targetInstalled = targetPackage.isNotBlank() && launchIntent() != null,
            authorized = app.settings.authorized,
            accessibilityConnected = AutobotAccessibilityService.instance.value != null,
            notificationsAllowed = app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            visionReady = app.visionReady,
            backgroundSettled = app.settings.backgroundAsked ||
                app.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(app.packageName),
        ),
    )

    fun updateTargetPackage(value: String) {
        app.settings.targetPackage = value.trim()
        targetPackage = app.settings.targetPackage
    }

    fun backgroundAsked() {
        app.settings.backgroundAsked = true
    }

    fun acceptRules() {
        app.settings.authorized = true
    }

    fun updateMaxRuntime(value: String) {
        app.settings.maxRuntimeMinutes = value
        maxRuntimeMinutes = value
    }

    fun updateUseCards(value: Boolean) {
        app.settings.useCards = value
        useCards = value
    }

    fun updateDragGesture(value: Boolean) {
        app.settings.dragGesture = value
        dragGesture = value
    }
}
