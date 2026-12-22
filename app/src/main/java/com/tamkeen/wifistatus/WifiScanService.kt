package com.tamkeen.wifistatus

import android.app.*
import android.content.*
import android.net.wifi.*
import android.os.*

class WifiScanService : Service() {
    companion object {
        const val ACTION_START = "com.tamkeen.wifistatus.action.START_MONITOR"
        @Volatile var isRunning: Boolean = false
            private set
    }

    private lateinit var wifi: WifiManager
    private val handler = Handler(Looper.getMainLooper())
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { submit() }
    }
    private val loop = object : Runnable {
        override fun run() {
            val prefs = getSharedPreferences("wifi_memory", MODE_PRIVATE)
            val enabled = prefs.getBoolean("monitor_enabled", false)
            val scheduleEnabled = prefs.getBoolean("schedule_enabled", false)
            val now = java.util.Calendar.getInstance()
            val minuteNow = now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE)
            val start = prefs.getInt("schedule_start_minute", 8 * 60)
            val end = prefs.getInt("schedule_end_minute", 22 * 60)
            val inWindow = if (start == end) true else if (start < end)
                minuteNow in start until end else minuteNow >= start || minuteNow < end
            if (enabled && (!scheduleEnabled || inWindow)) {
                try { if (wifi.isWifiEnabled) wifi.startScan() } catch (_: Exception) { }
            }
            val requested = prefs.getInt("scan_interval_minutes", 5).coerceIn(1, 30)
            val batterySaver = prefs.getBoolean("battery_saver", true)
            val effective = if (batterySaver) maxOf(requested, 10) else requested
            handler.postDelayed(this, effective * 60_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("wifi_scan", "مراقبة Wi-Fi", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, "wifi_scan")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("مدير الشبكات المفتوحة")
                .setContentText("يفحص الشبكات المفتوحة ويقترحها على Android")
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("مدير الشبكات المفتوحة")
                .setContentText("يراقب الشبكات")
                .setOngoing(true).build()
        }
        startForeground(41, notification)
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
        loop.run()
    }

    private fun submit() {
        if (Build.VERSION.SDK_INT < 29) return
        try {
            val ssids = wifi.scanResults.filter { result ->
                result.SSID.isNotBlank() && run {
                    val caps = result.capabilities?.uppercase() ?: ""
                    !listOf("WEP", "WPA", "WPA2", "WPA3", "SAE", "EAP", "PSK", "OWE").any { caps.contains(it) }
                }
            }.map { it.SSID }.distinct()
            // Add each SSID once. Re-submitting every scan creates duplicate suggestions.
            ssids.forEach { WifiSuggestionManager.addOpenNetwork(this, wifi, it) }
        } catch (e: Exception) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Do not resurrect monitoring after the user or Android has stopped this service.
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        getSharedPreferences("wifi_memory", MODE_PRIVATE).edit().putBoolean("monitor_enabled", true).apply()
        handler.removeCallbacks(loop)
        loop.run()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacks(loop)
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
        // Preserve the user's opt-in across an unexpected process death or device reboot.
        // Explicit stop actions clear this preference before stopping the service.
        super.onDestroy()
    }
}
