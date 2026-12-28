package com.mindinventory.autobot.service

import android.os.PowerManager
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SafetyTest {
    private val cool = PowerManager.THERMAL_STATUS_NONE

    @Test
    fun lowBatteryIsUnsafeOnlyWhenNotCharging() {
        assertNotNull(unsafeReason(5, false, cool))
        assertNull(unsafeReason(6, false, cool))
        assertNull(unsafeReason(5, true, cool))
        assertNull(unsafeReason(16, false, cool))
        assertNull(unsafeReason(null, false, cool))
    }

    @Test
    fun severeHeatIsUnsafeEvenWhileCharging() {
        assertNotNull(unsafeReason(90, true, PowerManager.THERMAL_STATUS_SEVERE))
        assertNull(unsafeReason(90, true, PowerManager.THERMAL_STATUS_MODERATE))
    }
}
