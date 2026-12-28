package com.mindinventory.autobot.feature.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartGateTest {
    private val ready = Prerequisites("game", "me", true, true, true, true, true, true)

    @Test fun readyNeedsNothing() = assertNull(nextSetupStep(ready))

    @Test fun eachMissingThingBlocks() {
        assertEquals(SetupStep.CHOOSE_GAME, nextSetupStep(ready.copy(targetPackage = "")))
        assertEquals(SetupStep.CHOOSE_GAME, nextSetupStep(ready.copy(targetPackage = "me")))
        assertEquals(SetupStep.CHOOSE_GAME, nextSetupStep(ready.copy(targetInstalled = false)))
        assertEquals(SetupStep.CONFIRM_RULES, nextSetupStep(ready.copy(authorized = false)))
        assertEquals(SetupStep.ALLOW_TAPPING, nextSetupStep(ready.copy(accessibilityConnected = false)))
        assertEquals(SetupStep.ALLOW_NOTIFICATIONS, nextSetupStep(ready.copy(notificationsAllowed = false)))
        assertEquals(SetupStep.ALLOW_BACKGROUND, nextSetupStep(ready.copy(backgroundSettled = false)))
        assertEquals(SetupStep.VISION_FAILED, nextSetupStep(ready.copy(visionReady = false)))
    }

    @Test fun findsTheGameOnlyWhenUnambiguous() {
        val game = InstalledApp("Dots & Boxes", "a")
        assertEquals(game, findGame(listOf(game, InstalledApp("Camera", "b"))))
        assertEquals("c", findGame(listOf(InstalledApp("Dots and Boxes Battle", "c")))?.packageName)
        assertNull(findGame(listOf(game, InstalledApp("Dots and Boxes", "c"))))
        assertNull(findGame(listOf(InstalledApp("Camera", "b"))))
    }
}
