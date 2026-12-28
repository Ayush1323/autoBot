package com.mindinventory.autobot

import android.content.Context

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var targetPackage: String
        get() = prefs.getString("targetPackage", "").orEmpty()
        set(value) {
            // Authorization is for one named app, so a different name needs a new confirmation.
            if (value != targetPackage) authorized = false
            prefs.edit().putString("targetPackage", value).apply()
        }

    var authorized: Boolean
        get() = prefs.getBoolean("authorized", false)
        set(value) = prefs.edit().putBoolean("authorized", value).apply()

    var maxRuntimeMinutes: String
        get() = prefs.getString("maxRuntimeMinutes", "120").orEmpty()
        set(value) = prefs.edit().putString("maxRuntimeMinutes", value).apply()

    var dragGesture: Boolean
        get() = prefs.getBoolean("dragGesture", false)
        set(value) = prefs.edit().putBoolean("dragGesture", value).apply()

    /** On, as asked for by the user of the test phone. Cards used in a match are gone afterwards. */
    var useCards: Boolean
        get() = prefs.getBoolean("usePowerCards", true)
        set(value) = prefs.edit().putBoolean("usePowerCards", value).apply()

    /** The background permission is asked for once; refusing it does not block START. */
    var backgroundAsked: Boolean
        get() = prefs.getBoolean("backgroundAsked", false)
        set(value) = prefs.edit().putBoolean("backgroundAsked", value).apply()

    fun maxRuntimeMillis(): Long = (maxRuntimeMinutes.toIntOrNull() ?: 120).coerceIn(1, 240) * 60_000L
}
