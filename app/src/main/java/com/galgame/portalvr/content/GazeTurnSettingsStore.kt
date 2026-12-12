package com.galgame.portalvr.content

import android.content.Context

internal class GazeTurnSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("gaze_turn_settings", Context.MODE_PRIVATE)

    fun load(): GazeTurnSettings {
        val settings = GazeTurnSettings.of(
            prefs.getBoolean(GazeTurnSettings.ENABLED_KEY, false),
            prefs.getInt(GazeTurnSettings.DWELL_KEY,
                prefs.getInt(GazeTurnSettings.LEGACY_START_KEY, GazeTurnSettings.DEFAULT_DWELL_MS)),
        )
        if (prefs.contains(GazeTurnSettings.LEGACY_START_KEY) || prefs.contains("end_ms")) save(settings)
        return settings
    }

    fun save(settings: GazeTurnSettings): Boolean = prefs.edit()
        .putBoolean(GazeTurnSettings.ENABLED_KEY, settings.enabled)
        .putInt(GazeTurnSettings.DWELL_KEY, settings.dwellMs)
        .remove(GazeTurnSettings.LEGACY_START_KEY)
        .remove("end_ms")
        .commit()
}