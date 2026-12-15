package com.swordfish.lemuroid.app.mobile.feature.settings

import android.content.pm.ActivityInfo

/**
 * Values stored for the "screen orientation" preference. They are shared by the settings UI
 * (SettingsScreen / SettingsManager) and by GameActivity, which maps them to the requested
 * activity orientation.
 */
object ScreenOrientation {
    const val SENSOR = "sensor"
    const val PORTRAIT = "portrait"
    const val LANDSCAPE = "landscape"

    /** Possible values, in the same order as the display names shown in the settings list. */
    val values = listOf(SENSOR, PORTRAIT, LANDSCAPE)

    fun toRequestedOrientation(value: String?): Int =
        when (value) {
            PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
}
