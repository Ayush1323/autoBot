package com.mindinventory.autobot.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import com.mindinventory.autobot.automation.session.SafetyMonitor

const val MIN_BATTERY_PERCENT = 5

/** [batteryPercent] is null when it cannot be read; the battery rule is then skipped. */
fun unsafeReason(batteryPercent: Int?, charging: Boolean, thermalStatus: Int): String? = when {
    thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> "Device is too hot"
    batteryPercent != null && batteryPercent <= MIN_BATTERY_PERCENT && !charging -> "Battery low ($batteryPercent%)"
    else -> null
}

class AndroidSafetyMonitor(private val context: Context) : SafetyMonitor {
    private val power = context.getSystemService(PowerManager::class.java)

    override fun unsafeReason(): String? {
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else null
        val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return unsafeReason(percent, charging, power.currentThermalStatus)
    }
}
