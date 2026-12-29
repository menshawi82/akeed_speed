package com.akeed.speed.settings

import com.akeed.speed.domain.AlertConfig

data class AppSettings(
    val calibrationPercent: Int = DEFAULT_CALIBRATION_PERCENT,
    val toleranceKmh: Int = AlertConfig.DEFAULT_TOLERANCE_KMH,
    val gaugeStyle: Int = DEFAULT_GAUGE_STYLE,
    val clockTheme: Int = DEFAULT_CLOCK_THEME,
    val themeMode: Int = DEFAULT_THEME_MODE,
    val autoStartOnBoot: Boolean = DEFAULT_AUTO_START_ON_BOOT,
    val overlayEnabled: Boolean = DEFAULT_OVERLAY_ENABLED,
    val idleClockEnabled: Boolean = DEFAULT_IDLE_CLOCK_ENABLED,
    val offlineMode: Boolean = DEFAULT_OFFLINE_MODE,
    val regionPackAutoDownload: Boolean = DEFAULT_REGION_PACK_AUTO_DOWNLOAD,
    val tomtomApiKey: String = DEFAULT_TOMTOM_API_KEY
) {
    companion object {
        const val DEFAULT_CALIBRATION_PERCENT = 0
        const val MIN_CALIBRATION_PERCENT = -10
        const val MAX_CALIBRATION_PERCENT = 15
        const val MIN_TOLERANCE_KMH = 0
        const val MAX_TOLERANCE_KMH = 30
        const val DEFAULT_GAUGE_STYLE = 3
        const val GAUGE_STYLE_COUNT = 4
        const val DEFAULT_CLOCK_THEME = 0
        const val CLOCK_THEME_COUNT = 3
        const val DEFAULT_THEME_MODE = AppTheme.MODE_AUTO
        const val THEME_MODE_COUNT = AppTheme.MODE_COUNT
        const val DEFAULT_AUTO_START_ON_BOOT = true
        const val DEFAULT_OVERLAY_ENABLED = false
        const val DEFAULT_IDLE_CLOCK_ENABLED = true
        const val DEFAULT_OFFLINE_MODE = false
        const val DEFAULT_REGION_PACK_AUTO_DOWNLOAD = true
        const val DEFAULT_TOMTOM_API_KEY = ""

        fun sanitizeCalibrationPercent(value: Int): Int =
            value.coerceIn(MIN_CALIBRATION_PERCENT, MAX_CALIBRATION_PERCENT)

        fun sanitizeToleranceKmh(value: Int): Int =
            value.coerceIn(MIN_TOLERANCE_KMH, MAX_TOLERANCE_KMH)

        fun sanitizeGaugeStyle(value: Int): Int =
            value.coerceIn(0, GAUGE_STYLE_COUNT - 1)

        fun sanitizeClockTheme(value: Int): Int =
            value.coerceIn(0, CLOCK_THEME_COUNT - 1)

        fun sanitizeThemeMode(value: Int): Int =
            value.coerceIn(0, THEME_MODE_COUNT - 1)
    }
}
