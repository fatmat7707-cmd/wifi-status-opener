package com.tamkeen.wifistatus

import android.app.*
import android.content.*
import android.net.wifi.*
import android.os.*

class WifiScanService : Service() {
    private lateinit var wifi: WifiManager
    private val handler = Handler(Looper.getMainLooper())
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { submit() }
    }
    private val loop = object : Runnable {
        override fun run() {
            try { if (wifi.isWifiEnabled) wifi.startScan() } catch (e: Exception) { }
            handler.postDelayed(this, 60000)
        }
    }

    override fun onCreate() {
        super.onCreate()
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
        registerReceiver(receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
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
            if (ssids.isNotEmpty()) {
                wifi.addNetworkSuggestions(ssids.map {
                    WifiNetworkSuggestion.Builder().setSsid(it).setIsAppInteractionRequired(false).build()
                })
            }
        } catch (e: Exception) { }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacks(loop)
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
        getSharedPreferences("wifi_memory", MODE_PRIVATE).edit().putBoolean("monitor_enabled", false).apply()
        super.onDestroy()
    }
}
