package com.akeed.speed.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppThemeTest {

    @Test
    fun nightModeIsAlwaysDark() {
        for (hour in 0..23) {
            assertTrue(AppTheme.isDark(AppTheme.MODE_NIGHT, hour))
        }
    }

    @Test
    fun dayModeIsAlwaysLight() {
        for (hour in 0..23) {
            assertFalse(AppTheme.isDark(AppTheme.MODE_DAY, hour))
        }
    }

    @Test
    fun autoModeIsLightDuringDayHours() {
        assertFalse(AppTheme.isDark(AppTheme.MODE_AUTO, 6))
        assertFalse(AppTheme.isDark(AppTheme.MODE_AUTO, 12))
        assertFalse(AppTheme.isDark(AppTheme.MODE_AUTO, 17))
    }

    @Test
    fun autoModeIsDarkDuringNightHours() {
        assertTrue(AppTheme.isDark(AppTheme.MODE_AUTO, 0))
        assertTrue(AppTheme.isDark(AppTheme.MODE_AUTO, 5))
        assertTrue(AppTheme.isDark(AppTheme.MODE_AUTO, 18))
        assertTrue(AppTheme.isDark(AppTheme.MODE_AUTO, 23))
    }

    @Test
    fun themeModeSanitizesOutOfRangeValues() {
        assertTrue(AppSettings.sanitizeThemeMode(-1) == AppTheme.MODE_NIGHT)
        assertTrue(AppSettings.sanitizeThemeMode(9) == AppTheme.MODE_AUTO)
        assertTrue(AppSettings.sanitizeThemeMode(AppTheme.MODE_DAY) == AppTheme.MODE_DAY)
    }
}
