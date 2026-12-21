package com.akeed.speed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.akeed.speed.settings.AppSettingsRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val settings = AppSettingsRepository(context).current()
                if (!settings.autoStartOnBoot) return
                runCatching { SpeedMonitorService.start(context) }
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                runCatching { context.startActivity(launchIntent) }
            }
        }
    }
}
