package com.tamkeen.wifistatus

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Restarts monitoring only when the user had explicitly enabled it before reboot. */
class MonitorBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("wifi_memory", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("monitor_enabled", false)) return
        val service = Intent(context, WifiScanService::class.java).setAction(WifiScanService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service)
            else context.startService(service)
        } catch (_: Exception) {
            prefs.edit().putBoolean("monitor_enabled", false).apply()
        }
    }
}
