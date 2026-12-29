package com.akeed.speed.settings

import android.content.Context
import android.content.SharedPreferences
import com.akeed.speed.domain.AlertConfig

class AppSettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun current(): AppSettings = AppSettings(
        calibrationPercent = AppSettings.sanitizeCalibrationPercent(
            prefs.getInt(KEY_CALIBRATION_PERCENT, AppSettings.DEFAULT_CALIBRATION_PERCENT)
        ),
        toleranceKmh = AppSettings.sanitizeToleranceKmh(
            prefs.getInt(KEY_TOLERANCE_KMH, AlertConfig.DEFAULT_TOLERANCE_KMH)
        ),
        gaugeStyle = AppSettings.sanitizeGaugeStyle(
            prefs.getInt(KEY_GAUGE_STYLE, AppSettings.DEFAULT_GAUGE_STYLE)
        ),
        clockTheme = AppSettings.sanitizeClockTheme(
            prefs.getInt(KEY_CLOCK_THEME, AppSettings.DEFAULT_CLOCK_THEME)
        ),
        themeMode = AppSettings.sanitizeThemeMode(
            prefs.getInt(KEY_THEME_MODE, AppSettings.DEFAULT_THEME_MODE)
        ),
        autoStartOnBoot = prefs.getBoolean(KEY_AUTO_START_ON_BOOT, AppSettings.DEFAULT_AUTO_START_ON_BOOT),
        overlayEnabled = prefs.getBoolean(KEY_OVERLAY_ENABLED, AppSettings.DEFAULT_OVERLAY_ENABLED),
        idleClockEnabled = prefs.getBoolean(KEY_IDLE_CLOCK_ENABLED, AppSettings.DEFAULT_IDLE_CLOCK_ENABLED),
        offlineMode = prefs.getBoolean(KEY_OFFLINE_MODE, AppSettings.DEFAULT_OFFLINE_MODE),
        regionPackAutoDownload = prefs.getBoolean(
            KEY_REGION_PACK_AUTO_DOWNLOAD,
            AppSettings.DEFAULT_REGION_PACK_AUTO_DOWNLOAD
        ),
        tomtomApiKey = prefs.getString(KEY_TOMTOM_API_KEY, AppSettings.DEFAULT_TOMTOM_API_KEY)
            ?.trim()
            .orEmpty()
    )

    fun setCalibrationPercent(value: Int) {
        prefs.edit()
            .putInt(KEY_CALIBRATION_PERCENT, AppSettings.sanitizeCalibrationPercent(value))
            .apply()
    }

    fun setToleranceKmh(value: Int) {
        prefs.edit()
            .putInt(KEY_TOLERANCE_KMH, AppSettings.sanitizeToleranceKmh(value))
            .apply()
    }

    fun setGaugeStyle(value: Int) {
        prefs.edit()
            .putInt(KEY_GAUGE_STYLE, AppSettings.sanitizeGaugeStyle(value))
            .apply()
    }

    fun setClockTheme(value: Int) {
        prefs.edit()
            .putInt(KEY_CLOCK_THEME, AppSettings.sanitizeClockTheme(value))
            .apply()
    }

    fun setThemeMode(value: Int) {
        prefs.edit()
            .putInt(KEY_THEME_MODE, AppSettings.sanitizeThemeMode(value))
            .apply()
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_AUTO_START_ON_BOOT, enabled)
            .apply()
    }

    fun setOverlayEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_OVERLAY_ENABLED, enabled)
            .apply()
    }

    fun setIdleClockEnabled(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_IDLE_CLOCK_ENABLED, enabled)
            .apply()
    }

    fun setOfflineMode(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_OFFLINE_MODE, enabled)
            .apply()
    }

    fun setRegionPackAutoDownload(enabled: Boolean) {
        prefs.edit()
            .putBoolean(KEY_REGION_PACK_AUTO_DOWNLOAD, enabled)
            .apply()
    }

    fun setTomTomApiKey(value: String) {
        prefs.edit()
            .putString(KEY_TOMTOM_API_KEY, value.trim())
            .apply()
    }

    fun registerListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun unregisterListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
    }

    companion object {
        private const val PREFS_NAME = "akeed_speed_settings"
        private const val KEY_CALIBRATION_PERCENT = "calibration_percent"
        private const val KEY_TOLERANCE_KMH = "tolerance_kmh"
        private const val KEY_GAUGE_STYLE = "gauge_style"
        private const val KEY_CLOCK_THEME = "clock_theme"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
        private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        private const val KEY_IDLE_CLOCK_ENABLED = "idle_clock_enabled"
        private const val KEY_OFFLINE_MODE = "offline_mode"
        private const val KEY_REGION_PACK_AUTO_DOWNLOAD = "region_pack_auto_download"
        private const val KEY_TOMTOM_API_KEY = "tomtom_api_key"
    }
}
