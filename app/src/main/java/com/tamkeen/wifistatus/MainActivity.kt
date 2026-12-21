package com.tamkeen.wifistatus

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        openHotspotLogin()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 36, 28, 36)
            setBackgroundColor(0xFFF3F7FB.toInt())
        }
        val title = TextView(this).apply {
            text = "فتح صفحة تسجيل كرت الشبكة"
            textSize = 24f
            setTextColor(0xFF0B3158.toInt())
            gravity = Gravity.CENTER
        }
        val description = TextView(this).apply {
            text = "يكتشف التطبيق بوابة الشبكة المتصلة ويحاول فتح صفحة تسجيل الكرت تلقائياً."
            textSize = 16f
            setTextColor(0xFF40566B.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        status = TextView(this).apply {
            text = "جارٍ فحص اتصال Wi‑Fi…"
            textSize = 15f
            setTextColor(0xFF40566B.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 24)
        }
        val button = Button(this).apply {
            text = "اكتشاف وفتح صفحة الكرت"
            isAllCaps = false
            setOnClickListener { openHotspotLogin() }
        }
        root.addView(title, match())
        root.addView(description, match())
        root.addView(status, match())
        root.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
    }

    private fun match() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun openHotspotLogin() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
        if (network == null) {
            showStatus("لا يوجد اتصال نشط. اتصل بشبكة Wi‑Fi ثم أعد المحاولة.")
            return
        }
        val capabilities = manager.getNetworkCapabilities(network)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            showStatus("الهاتف ليس متصلاً عبر Wi‑Fi حالياً.")
            return
        }

        showStatus("تم اكتشاف Wi‑Fi. جارٍ البحث عن صفحة تسجيل هذه الشبكة…")
        Thread {
            val target = discoverPortalUrl(network, manager)
            runOnUiThread {
                if (target == null) {
                    showStatus("تعذر اكتشاف صفحة البوابة. أعد الاتصال بالشبكة ثم حاول مجدداً.")
                    return@runOnUiThread
                }
                showStatus("تم العثور على عنوان الشبكة. جارٍ فتحه…")
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target)))
                } catch (_: Exception) {
                    Toast.makeText(this, "تعذر فتح المتصفح.", Toast.LENGTH_LONG).show()
                    showStatus("تعذر فتح الصفحة. تأكد من وجود متصفح.")
                }
            }
        }.start()
    }

    /**
     * First ask Android's standard HTTP connectivity-check endpoint.
     * Captive portals commonly redirect this request to their own login URL.
     * If no redirect is detected, try a network-local m.com alias (only when
     * it resolves to a private address), then the DHCP default gateway.
     */
    private fun discoverPortalUrl(network: Network, manager: ConnectivityManager): String? {
        val probes = listOf("http://connectivitycheck.gstatic.com/generate_204")
        for (probe in probes) {
            var connection: HttpURLConnection? = null
            try {
                connection = network.openConnection(URL(probe)) as HttpURLConnection
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 4500
                connection.readTimeout = 4500
                connection.requestMethod = "GET"
                connection.setRequestProperty("Cache-Control", "no-cache")
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (!location.isNullOrBlank()) {
                        return URL(URL(probe), location).toString()
                    }
                }
                // A captive portal may return its login HTML with status 200.
                if (code != 204 && code !in 300..399) return probe
            } catch (_: Exception) {
                // Continue with network-specific discovery methods.
            } finally {
                connection?.disconnect()
            }
        }

        // Some hotspot operators publish a local DNS alias such as m.com.
        // Use it only if this Wi-Fi network resolves it to a private IP.
        try {
            val addresses = network.getAllByName("m.com")
            if (addresses.any { isPrivateAddress(it) }) return "http://m.com/"
        } catch (_: Exception) {
            // This network does not provide that local alias.
        }

        // Last resort: obtain the gateway from this Wi-Fi network's DHCP routes.
        val properties = manager.getLinkProperties(network)
        val gateway = properties?.routes
            ?.firstOrNull { it.isDefaultRoute }
            ?.gateway
        if (gateway != null) {
            val host = gateway.hostAddress ?: return null
            return "http://$host/"
        }
        return null
    }

    private fun isPrivateAddress(address: InetAddress): Boolean =
        address.isSiteLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress

    private fun showStatus(message: String) { status.text = message }
}
