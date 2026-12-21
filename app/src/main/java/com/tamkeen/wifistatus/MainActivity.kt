package com.tamkeen.wifistatus

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        openGatewayPage()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 36, 28, 36)
            setBackgroundColor(0xFFF3F7FB.toInt())
        }
        val title = TextView(this).apply {
            text = "فتح صفحة شبكة Wi‑Fi"
            textSize = 25f
            setTextColor(0xFF0B3158.toInt())
            gravity = Gravity.CENTER
        }
        val description = TextView(this).apply {
            text = "يكتشف التطبيق بوابة الشبكة المتصل بها ويحاول فتح صفحتها الرئيسية."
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
            text = "فتح صفحة الشبكة الآن"
            isAllCaps = false
            setOnClickListener { openGatewayPage() }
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

    private fun openGatewayPage() {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork
        if (network == null) {
            showStatus("لا يوجد اتصال شبكة نشط. اتصل بشبكة Wi‑Fi ثم أعد المحاولة.")
            return
        }
        val capabilities = manager.getNetworkCapabilities(network)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            showStatus("الهاتف ليس متصلاً عبر Wi‑Fi حالياً.")
            return
        }
        val properties = manager.getLinkProperties(network)
        val gateway = properties?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress
            ?: properties?.routes?.firstOrNull { it.isDefaultRoute && it.gateway != null }
                ?.gateway?.hostAddress

        if (gateway.isNullOrBlank()) {
            showStatus("لم أتمكن من اكتشاف عنوان بوابة هذه الشبكة.")
            return
        }

        showStatus("تم اكتشاف بوابة الشبكة: $gateway\nجارٍ فتح الصفحة الرئيسية…")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("http://$gateway/")))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح المتصفح لعنوان الشبكة.", Toast.LENGTH_LONG).show()
            showStatus("عنوان البوابة: $gateway\nتعذر فتح المتصفح.")
        }
    }

    private fun showStatus(message: String) { status.text = message }
}
