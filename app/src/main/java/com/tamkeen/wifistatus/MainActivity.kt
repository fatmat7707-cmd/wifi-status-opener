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
            text = "يتحقق التطبيق من اتصال Wi‑Fi ثم يطلب صفحة HTTP عادية لتسمح لبوابة الشبكة بتحويلك إلى تسجيل الدخول."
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
            text = "فتح صفحة تسجيل الكرت"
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

        // An ordinary HTTP request lets a MikroTik Hotspot intercept and redirect
        // unauthenticated users to its configured voucher/login page.
        val loginTriggerUrl = "http://neverssl.com/"
        showStatus("تم التحقق من اتصال Wi‑Fi. جارٍ طلب صفحة تسجيل الدخول…")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(loginTriggerUrl)))
        } catch (_: Exception) {
            Toast.makeText(this, "تعذر فتح المتصفح.", Toast.LENGTH_LONG).show()
            showStatus("تعذر فتح صفحة تسجيل الدخول. تأكد من وجود متصفح.")
        }
    }

    private fun showStatus(message: String) { status.text = message }
}
