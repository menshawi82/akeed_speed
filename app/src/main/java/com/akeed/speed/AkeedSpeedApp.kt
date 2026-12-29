package com.akeed.speed

import android.app.Application
import com.akeed.speed.settings.AppTheme

class AkeedSpeedApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppTheme.applyToApp(this)
    }
}
