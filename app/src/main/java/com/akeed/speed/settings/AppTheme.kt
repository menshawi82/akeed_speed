package com.akeed.speed.settings

import android.content.Context
import android.content.res.Configuration
import androidx.appcompat.app.AppCompatDelegate
import java.util.Calendar

object AppTheme {
    const val MODE_NIGHT = 0
    const val MODE_DAY = 1
    const val MODE_AUTO = 2
    const val MODE_COUNT = 3
    const val AUTO_DAY_START_HOUR = 6
    const val AUTO_NIGHT_START_HOUR = 18

    fun isDark(mode: Int, hourOfDay: Int): Boolean = when (mode) {
        MODE_DAY -> false
        MODE_NIGHT -> true
        else -> hourOfDay < AUTO_DAY_START_HOUR || hourOfDay >= AUTO_NIGHT_START_HOUR
    }

    fun isDarkNow(context: Context): Boolean {
        val mode = AppSettingsRepository(context).current().themeMode
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return isDark(mode, hour)
    }

    fun applyToApp(context: Context) {
        AppCompatDelegate.setDefaultNightMode(
            if (isDarkNow(context)) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    fun themedContext(context: Context): Context {
        val config = Configuration(context.resources.configuration)
        val nightBit = if (isDarkNow(context)) {
            Configuration.UI_MODE_NIGHT_YES
        } else {
            Configuration.UI_MODE_NIGHT_NO
        }
        config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBit
        return context.createConfigurationContext(config)
    }
}
