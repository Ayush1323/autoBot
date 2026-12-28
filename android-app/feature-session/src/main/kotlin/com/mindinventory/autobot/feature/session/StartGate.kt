package com.mindinventory.autobot.feature.session

data class Prerequisites(
    val targetPackage: String,
    val ownPackage: String,
    val targetInstalled: Boolean,
    val authorized: Boolean,
    val accessibilityConnected: Boolean,
    val notificationsAllowed: Boolean,
    val visionReady: Boolean,
    /** Allowed to run without battery limits, or already asked. */
    val backgroundSettled: Boolean,
)

/** What START still has to ask for, in the order it asks. */
enum class SetupStep { VISION_FAILED, CHOOSE_GAME, CONFIRM_RULES, ALLOW_TAPPING, ALLOW_NOTIFICATIONS, ALLOW_BACKGROUND }

/** Null means a session may be started. */
fun nextSetupStep(p: Prerequisites): SetupStep? = when {
    !p.visionReady -> SetupStep.VISION_FAILED
    p.targetPackage.isBlank() || p.targetPackage == p.ownPackage || !p.targetInstalled -> SetupStep.CHOOSE_GAME
    !p.authorized -> SetupStep.CONFIRM_RULES
    !p.accessibilityConnected -> SetupStep.ALLOW_TAPPING
    !p.notificationsAllowed -> SetupStep.ALLOW_NOTIFICATIONS
    !p.backgroundSettled -> SetupStep.ALLOW_BACKGROUND
    else -> null
}

private val GAME_NAME = Regex("dots?\\s*(&|and|n|'n')?\\s*box", RegexOption.IGNORE_CASE)

/** The installed game, if exactly one app has a Dots and Boxes name. */
fun findGame(apps: List<InstalledApp>): InstalledApp? = apps.singleOrNull { GAME_NAME.containsMatchIn(it.name) }
