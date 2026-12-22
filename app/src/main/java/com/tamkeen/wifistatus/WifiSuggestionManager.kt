package com.tamkeen.wifistatus

import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build

/**
 * Keeps the app's open-network suggestions idempotent across repeated scans.
 * Android remains responsible for deciding whether and when to connect.
 */
object WifiSuggestionManager {
    private const val PREFS_NAME = "wifi_memory"
    private const val KEY_SUGGESTED_SSIDS = "suggested_open_ssids"

    fun addOpenNetwork(context: Context, wifi: WifiManager, ssid: String): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || ssid.isBlank()) {
            return -1
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val known = prefs.getStringSet(KEY_SUGGESTED_SSIDS, emptySet())?.toSet() ?: emptySet()
        if (ssid in known) return WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS

        val suggestion = WifiNetworkSuggestion.Builder()
            .setSsid(ssid)
            .setIsAppInteractionRequired(false)
            .build()

        val result = wifi.addNetworkSuggestions(listOf(suggestion))
        if (result == WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS ||
            result == WifiManager.STATUS_NETWORK_SUGGESTIONS_ERROR_ADD_DUPLICATE
        ) {
            prefs.edit()
                .putStringSet(KEY_SUGGESTED_SSIDS, known + ssid)
                .apply()
            return WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS
        }
        return result
    }
}
