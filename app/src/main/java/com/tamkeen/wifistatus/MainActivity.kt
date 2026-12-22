package com.tamkeen.wifistatus

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.*
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.*
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.text.InputType
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class MainActivity : Activity() {
    private lateinit var wifi: WifiManager
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var hiddenList: LinearLayout
    private lateinit var hiddenButton: Button
    private lateinit var monitorButton: Button
    private lateinit var autoConnectButton: Button
    private lateinit var connectedName: TextView
    private lateinit var signalGauge: SignalGaugeView
    private lateinit var signalText: TextView
    private var requestedNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var portalLookupInProgress = false
    private var lastPortalLaunchUrl: String? = null
    private var lastPortalLaunchAt = 0L
    private var pendingBackupPassphrase: String? = null
    private val prefs by lazy { getSharedPreferences("wifi_memory", MODE_PRIVATE) }
    private val portals get() = prefs.getStringSet("portals", emptySet()) ?: emptySet()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { render(); updateConnectionIndicator() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val root = LinearLayout(this).apply {
            orientation = 1
            setPadding(24, 24, 24, 24)
            setBackgroundColor(0xFFF5F8FC.toInt())
        }
        root.addView(TextView(this).apply {
            text = "مدير الشبكات المفتوحة"
            textSize = 25f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 8)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFF0B3158.toInt())
        }, lp())
        root.addView(TextView(this).apply {
            text = "يراقب الشبكات المفتوحة ويقترحها على Android للاتصال التلقائي. شبكات الكروت المحفوظة تظهر أولاً حسب قوة الإشارة."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF40566B.toInt())
        }, lp())
        status = TextView(this).apply {
            text = "امنح الأذونات المطلوبة ثم شغّل المراقبة."
            setPadding(0, 12, 0, 12)
            setTextColor(0xFF40566B.toInt())
        }
        root.addView(status, lp())
        val connectionPanel = LinearLayout(this).apply {
            orientation = 1
            setPadding(14, 12, 14, 12)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFFE6F0FA.toInt())
                cornerRadius = 28f
                setStroke(1, 0xFFD5E3F0.toInt())
            }
        }
        connectedName = TextView(this).apply {
            text = "جارٍ التحقق من اتصال Wi-Fi..."
            textSize = 16f
            setTextColor(0xFF0B3158.toInt())
        }
        signalText = TextView(this).apply {
            text = "قوة الإشارة: غير متاحة"
            textSize = 13f
            setTextColor(0xFF40566B.toInt())
        }
        val connectionInfo = LinearLayout(this).apply {
            orientation = 0
            gravity = Gravity.CENTER_VERTICAL
        }
        signalGauge = SignalGaugeView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply { marginEnd = dp(12) }
        }
        connectionInfo.addView(signalGauge)
        connectionInfo.addView(connectedName, LinearLayout.LayoutParams(0, -2, 1f))
        connectionPanel.addView(connectionInfo, lp())
        connectionPanel.addView(signalText, lp())
        connectionPanel.isClickable = false
        connectedName.isClickable = false
        root.addView(connectionPanel, lp())
        val actionGrid = GridLayout(this).apply {
            columnCount = 2
            useDefaultMargins = false
            alignmentMode = GridLayout.ALIGN_MARGINS
        }
        fun addTile(label: String, action: () -> Unit, target: Button? = null) {
            val tile = target ?: Button(this)
            tile.text = label
            tile.isAllCaps = false
            tile.textSize = 13f
            tile.gravity = Gravity.CENTER
            tile.setPadding(dp(7), dp(8), dp(7), dp(8))
            tile.minHeight = dp(82)
            tile.setOnClickListener { action() }
            val params = GridLayout.LayoutParams().apply {
                width = 0
                height = dp(88)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
            actionGrid.addView(tile, params)
        }
        addTile("فتح صفحة دخول الشبكة\nالمتصلة", { openConnectedNetworkPage() })
        addTile("المراقبة التلقائية", {
            if (prefs.getBoolean("monitor_enabled", false)) stopMonitor() else startMonitor()
        }, monitorButton)
        addTile("الاتصال التلقائي\nبالشبكات الموثوقة", { toggleTrustedAutoConnect() }, autoConnectButton)
        addTile("فحص الشبكات\nالآن", { scan() })
        addTile("حفظ المنظومة\nالحالية", { saveCurrentSystem() })
        addTile("حفظ رقم كرت\nيدوياً", { saveCardManually() })
        addTile("ربط نقطة بث\nبمنظومة", { linkCurrentAccessPoint() })
        addTile("إدارة الكروت\nالمحفوظة", { showSavedCards() })
        addTile("المفضلة والمحظورة", { showAccessPointManager() })
        addTile("تقارير الشبكات\nوتصدير CSV", { exportReport() })
        addTile("إعدادات المراقبة\nوالبطارية", { showMonitorSettings() })
        addTile("نسخة احتياطية\nمشفرة", { startBackupFlow() })
        addTile("استعادة نسخة\nاحتياطية", { startRestoreFlow() })
        addTile("إعدادات Wi-Fi", { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) })
        addTile("الشبكات المخفية", { showHiddenNetworks() }, hiddenButton)
        root.addView(actionGrid, lp())
        monitorButton = Button(this).apply {
            setOnClickListener {
                if (prefs.getBoolean("monitor_enabled", false)) stopMonitor() else startMonitor()
            }
        }
        root.addView(monitorButton, lp())
        autoConnectButton = Button(this).apply {
            setOnClickListener { toggleTrustedAutoConnect() }
        }
        root.addView(autoConnectButton, lp())
        root.addView(Button(this).apply {
            text = "فحص الشبكات الآن"
            setOnClickListener { scan() }
        }, lp())
        root.addView(Button(this).apply {
            text = "حفظ المنظومة الحالية"
            setOnClickListener { saveCurrentSystem() }
        }, lp())
        root.addView(Button(this).apply {
            text = "حفظ رقم كرت يدوياً"
            setOnClickListener { saveCardManually() }
        }, lp())
        root.addView(Button(this).apply {
            text = "ربط نقطة البث الحالية بمنظومة"
            setOnClickListener { linkCurrentAccessPoint() }
        }, lp())
        root.addView(Button(this).apply {
            text = "إدارة الكروت المحفوظة"
            setOnClickListener { showSavedCards() }
        }, lp())
        root.addView(Button(this).apply {
            text = "إدارة المفضلة والشبكات المحظورة"
            setOnClickListener { showAccessPointManager() }
        }, lp())
        root.addView(Button(this).apply {
            text = "تصدير سجل وتقارير الشبكات CSV"
            setOnClickListener { exportReport() }
        }, lp())
        root.addView(Button(this).apply {
            text = "إعدادات المراقبة والبطارية والجدولة"
            setOnClickListener { showMonitorSettings() }
        }, lp())
        root.addView(Button(this).apply {
            text = "إنشاء نسخة احتياطية مشفرة"
            setOnClickListener { startBackupFlow() }
        }, lp())
        root.addView(Button(this).apply {
            text = "استعادة نسخة احتياطية"
            setOnClickListener { startRestoreFlow() }
        }, lp())
        root.addView(TextView(this).apply {
            text = "الشبكات المفتوحة القريبة"
            textSize = 18f
            setTextColor(0xFF0B3158.toInt())
            setPadding(0, 16, 0, 8)
        }, lp())
        list = LinearLayout(this).apply { orientation = 1 }
        root.addView(list, lp())
        hiddenButton = Button(this).apply {
            text = "◉  الشبكات المخفية المكتشفة"
            textSize = 15f
            setOnClickListener { showHiddenNetworks() }
        }
        root.addView(hiddenButton, lp())
        hiddenList = LinearLayout(this).apply {
            orientation = 1
            visibility = android.view.View.GONE
        }
        styleApp(root)
        setContentView(ScrollView(this).apply { isFillViewport = true; addView(root) })
        val scanFilter = IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, scanFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, scanFilter)
        }
        updateMonitorButton()
        askPermissions()
    }

    private fun styleApp(root: LinearLayout) {
        fun visit(group: android.view.ViewGroup) {
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child is Button) {
                    child.isAllCaps = false
                    child.textSize = 14f
                    child.setTextColor(0xFF123B61.toInt())
                    child.background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(0xFFE6EFF7.toInt())
                        cornerRadius = 18f
                        setStroke(1, 0xFFD0DFEC.toInt())
                    }
                    child.minimumHeight = 48
                    child.setPadding(16, 10, 16, 10)
                }
                if (child is android.view.ViewGroup) visit(child)
            }
        }
        visit(root)
    }
    private fun lp() = LinearLayout.LayoutParams(-1, -2)


    private fun refreshMonitorService() {
        if (!prefs.getBoolean("monitor_enabled", false)) return
        val intent = Intent(this, WifiScanService::class.java).setAction(WifiScanService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        } catch (e: Exception) {
            status.text = "تعذر تحديث إعدادات المراقبة: ${e.localizedMessage}"
        }
    }

    private fun showMonitorSettings() {
        val interval = prefs.getInt("scan_interval_minutes", 5)
        val saver = prefs.getBoolean("battery_saver", true)
        val scheduled = prefs.getBoolean("schedule_enabled", false)
        val start = prefs.getInt("schedule_start_minute", 8 * 60)
        val end = prefs.getInt("schedule_end_minute", 22 * 60)
        fun timeLabel(value: Int): String = "%02d:%02d".format(value / 60, value % 60)
        val items = arrayOf(
            "فترة الفحص: كل $interval دقيقة",
            "توفير البطارية: ${if (saver) "مفعّل (10 دقائق كحد أدنى)" else "متوقف"}",
            "الجدولة: ${if (scheduled) "مفعّلة" else "متوقفة"}",
            "وقت بدء الفحص: ${timeLabel(start)}",
            "وقت إيقاف الفحص: ${timeLabel(end)}"
        )
        AlertDialog.Builder(this)
            .setTitle("إعدادات المراقبة")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        val options = arrayOf("1 دقيقة", "3 دقائق", "5 دقائق", "10 دقائق", "15 دقيقة")
                        val values = intArrayOf(1, 3, 5, 10, 15)
                        AlertDialog.Builder(this).setTitle("فترة الفحص")
                            .setItems(options) { _, selected ->
                                prefs.edit().putInt("scan_interval_minutes", values[selected]).apply()
                                refreshMonitorService()
                                showMonitorSettings()
                            }.setNegativeButton("إلغاء", null).show()
                    }
                    1 -> {
                        prefs.edit().putBoolean("battery_saver", !saver).apply()
                        refreshMonitorService()
                        showMonitorSettings()
                    }
                    2 -> {
                        prefs.edit().putBoolean("schedule_enabled", !scheduled).apply()
                        refreshMonitorService()
                        showMonitorSettings()
                    }
                    3, 4 -> {
                        val initial = if (which == 3) start else end
                        TimePickerDialog(this, { _, hour, minute ->
                            val value = hour * 60 + minute
                            prefs.edit().putInt(if (which == 3) "schedule_start_minute" else "schedule_end_minute", value).apply()
                            refreshMonitorService()
                            showMonitorSettings()
                        }, initial / 60, initial % 60, true).show()
                    }
                }
            }
            .setNegativeButton("إغلاق", null)
            .show()
    }

    private fun updateMonitorButton() {
        val running = prefs.getBoolean("monitor_enabled", false)
        monitorButton.text = if (running) "إيقاف المراقبة التلقائية" else "تشغيل المراقبة التلقائية"
        status.text = if (running) "المراقبة التلقائية تعمل في الخلفية." else "المراقبة متوقفة. يمكنك تشغيلها عند الحاجة."
        if (::autoConnectButton.isInitialized) {
            autoConnectButton.text = if (prefs.getBoolean("auto_connect_trusted_open", false))
                "إيقاف الاتصال التلقائي بالشبكات المفتوحة الموثوقة"
            else "تشغيل الاتصال التلقائي بالشبكات المفتوحة الموثوقة"
        }
    }

    private fun askPermissions() {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.POST_NOTIFICATIONS)
        if (p.isNotEmpty()) requestPermissions(p.toTypedArray(), 7)
    }

    private fun permitted() = Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun startMonitor() {
        if (!permitted()) { askPermissions(); return }
        if (!wifi.isWifiEnabled) {
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            status.text = "فعّل Wi-Fi ثم ارجع واضغط تشغيل المراقبة."
            return
        }
        val i = Intent(this, WifiScanService::class.java).setAction(WifiScanService.ACTION_START)
        try {
            // Persist the user's explicit choice before starting the foreground service.
            prefs.edit().putBoolean("monitor_enabled", true).apply()
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            updateMonitorButton()
            scan()
        } catch (e: Exception) {
            prefs.edit().putBoolean("monitor_enabled", false).apply()
            updateMonitorButton()
            status.text = "تعذر تشغيل المراقبة: ${e.localizedMessage}"
        }
    }

    private fun toggleTrustedAutoConnect() {
        val enable = !prefs.getBoolean("auto_connect_trusted_open", false)
        if (enable && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            status.text = "الاتصال التلقائي المقترح يحتاج Android 10 أو أحدث. يمكنك اختيار الشبكة يدوياً."
            return
        }
        if (enable && !permitted()) {
            askPermissions()
            status.text = "امنح أذونات Wi-Fi المطلوبة ثم أعد تشغيل ميزة الاتصال التلقائي."
            return
        }
        if (enable && !prefs.getBoolean("monitor_enabled", false)) {
            prefs.edit().putBoolean("auto_connect_trusted_open", true).apply()
            startMonitor()
        } else {
            prefs.edit().putBoolean("auto_connect_trusted_open", enable).apply()
            updateMonitorButton()
            status.text = if (enable)
                "الاتصال التلقائي مفعّل للشبكات المفتوحة التي سبق أن تأكد أن لديها إنترنت مباشراً. قد يطلب Android موافقتك."
            else "تم إيقاف الاتصال التلقائي. ستستمر المراقبة وفق إعدادها."
        }
    }

    private fun stopMonitor() {
        stopService(Intent(this, WifiScanService::class.java))
        prefs.edit().putBoolean("monitor_enabled", false).apply()
        updateMonitorButton()
        status.text = "تم إيقاف المراقبة والفحص الدوري. اتصال Wi-Fi الحالي لم يتغير."
    }

    private fun scan() {
        if (!permitted()) { askPermissions(); return }
        try {
            wifi.startScan()
            render()
            status.text = "تم طلب فحص الشبكات. قد يقيّد Android تكرار الفحص."
        } catch (e: Exception) {
            status.text = "تحقق من إذن الموقع وتشغيل خدمات الموقع."
        }
    }

    private fun open(s: ScanResult) = s.SSID.isNotBlank() && run {
        val c = s.capabilities?.uppercase() ?: ""
        !listOf("WEP", "WPA", "WPA2", "WPA3", "SAE", "EAP", "PSK", "OWE").any { c.contains(it) }
    }

    private fun render() {
        if (!permitted()) return
        val savedPoints = try { NetworkDatabase.getInstance(this).getAccessPoints() } catch (_: Exception) { emptyList() }
        val scans = try { wifi.scanResults } catch (_: Exception) { emptyList() }
        val items = scans.filter { open(it) }
            .filter { scan -> savedPoints.none { it.blocked && it.ssid == scan.SSID && (it.bssid == null || it.bssid == scan.BSSID) } }
            .distinctBy { it.BSSID ?: it.SSID }
            .sortedWith(compareByDescending<ScanResult> { scan -> savedPoints.any { it.favorite && it.ssid == scan.SSID } }
                .thenByDescending<ScanResult> { portals.contains(it.SSID) }.thenByDescending { it.level })
        val hiddenItems = scans.filter { it.SSID.isNullOrBlank() }
            .distinctBy { it.BSSID ?: "${it.frequency}-${it.level}" }
            .sortedByDescending { it.level }
        hiddenButton.text = "◉  الشبكات المخفية المكتشفة (" + hiddenItems.size + ")"

        list.removeAllViews()
        hiddenList.removeAllViews()
        if (items.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "لا توجد شبكات مفتوحة ظاهرة حالياً."
                setTextColor(0xFF40566B.toInt())
            })
        }
        items.forEach { s ->
            try { NetworkDatabase.getInstance(this).recordAccessPoint(null, s.SSID, s.BSSID, s.frequency) } catch (_: Exception) { }
            val row = LinearLayout(this).apply {
                orientation = 1
                setPadding(14, 12, 14, 12)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFFFFFFF.toInt())
                    cornerRadius = 22f
                    setStroke(1, 0xFFE1EAF2.toInt())
                }
            }
            val networkInfo = LinearLayout(this).apply { orientation = 0; gravity = Gravity.CENTER_VERTICAL }
            networkInfo.addView(SignalGaugeView(this).apply {
                setDbm(s.level)
                layoutParams = LinearLayout.LayoutParams(dp(68), dp(68)).apply { marginEnd = dp(12) }
            })
            val details = LinearLayout(this).apply { orientation = 1 }
            details.addView(TextView(this).apply {
                text = s.SSID; textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFF0B3158.toInt())
            })
            details.addView(TextView(this).apply {
                text = if (portals.contains(s.SSID)) "بوابة كرت محفوظة" else "شبكة مفتوحة • غير متصلة"
                textSize = 12f; setTextColor(0xFF52677A.toInt())
            })
            networkInfo.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(networkInfo)
            row.addView(TextView(this).apply {
                text = "قوة الإشارة بالديسيبل ملي واط (dBm)"
                textSize = 11f; setTextColor(0xFF718398.toInt())
                setPadding(0, dp(5), 0, dp(2))
            })
            row.addView(Button(this).apply {
                text = "الانتقال إلى هذه الشبكة"
                setOnClickListener { requestWifiConnection(s.SSID) }
            })
            val point = savedPoints.firstOrNull { it.ssid == s.SSID && (it.bssid == s.BSSID || it.bssid == null) }
            row.addView(Button(this).apply {
                text = if (point?.favorite == true) "إزالة من المفضلة" else "إضافة للمفضلة"
                setOnClickListener {
                    val id = NetworkDatabase.getInstance(this@MainActivity).recordAccessPoint(null, s.SSID, s.BSSID, s.frequency)
                    NetworkDatabase.getInstance(this@MainActivity).setAccessPointFlags(id, favorite = point?.favorite != true)
                    render()
                }
            })
            row.addView(Button(this).apply {
                text = "حظر هذه الشبكة"
                setOnClickListener {
                    val id = NetworkDatabase.getInstance(this@MainActivity).recordAccessPoint(null, s.SSID, s.BSSID, s.frequency)
                    NetworkDatabase.getInstance(this@MainActivity).setAccessPointFlags(id, blocked = true)
                    render()
                }
            })
            val params = lp(); params.bottomMargin = 8
            list.addView(row, params)
        }

        if (hiddenItems.isEmpty()) {
            hiddenList.addView(TextView(this).apply {
                text = "لا توجد نقاط بث باسم مخفي ظاهرة في نتائج الفحص الحالية."
                setTextColor(0xFF718398.toInt())
            })
        } else hiddenItems.forEach { s ->
            val row = LinearLayout(this).apply {
                orientation = 1; setPadding(14, 12, 14, 12)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFFFFFFF.toInt()); cornerRadius = 18f
                    setStroke(1, 0xFFE1EAF2.toInt())
                }
            }
            row.addView(TextView(this).apply {
                text = "شبكة مخفية • الاسم غير متاح"
                textSize = 15f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(0xFF0B3158.toInt())
            })
            row.addView(TextView(this).apply {
                text = "BSSID: ${s.BSSID ?: "غير متاح"}\nالتردد: ${s.frequency} MHz\nقوة الإشارة: ${s.level} dBm"
                textSize = 12f; setTextColor(0xFF52677A.toInt())
            })
            row.addView(Button(this).apply {
                text = "نسخ BSSID"
                isEnabled = !s.BSSID.isNullOrBlank()
                setOnClickListener {
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BSSID", s.BSSID))
                    status.text = "تم نسخ عنوان نقطة البث المخفية."
                }
            })
            val params = lp(); params.bottomMargin = 8
            hiddenList.addView(row, params)
        }
    }

    private fun showHiddenNetworks() {
        if (!permitted()) { askPermissions(); return }
        val hidden = try { wifi.scanResults.filter { it.SSID.isNullOrBlank() }.distinctBy { it.BSSID ?: (it.frequency.toString() + "-" + it.level) }.sortedByDescending { it.level } } catch (_: Exception) { emptyList() }
        if (hidden.isEmpty()) {
            AlertDialog.Builder(this).setTitle("الشبكات المخفية")
                .setMessage("لا توجد شبكات مخفية في نتائج الفحص الحالية. اضغط فحص الشبكات الآن ثم حاول مجدداً. قد يمنع Android ظهور بعض الشبكات.")
                .setPositiveButton("فحص الآن") { _, _ -> scan() }.setNegativeButton("إغلاق", null).show()
            return
        }
        val labels = hidden.mapIndexed { index, item ->
            (index + 1).toString() + ".  " + (item.BSSID ?: "BSSID غير متاح") + "  •  " + item.level + " dBm"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("الشبكات المخفية المكتشفة (" + hidden.size + ")")
            .setItems(labels) { _, selected ->
                val item = hidden[selected]
                val details = "الاسم: مخفي أو غير متاح\\nBSSID: " + (item.BSSID ?: "غير متاح") +
                    "\\nقوة الإشارة: " + item.level + " dBm\\nالتردد: " + item.frequency + " MHz"
                val builder = AlertDialog.Builder(this).setTitle("تفاصيل الشبكة المخفية").setMessage(details)
                    .setNegativeButton("رجوع") { _, _ -> showHiddenNetworks() }
                if (!item.BSSID.isNullOrBlank()) builder.setPositiveButton("نسخ BSSID") { _, _ ->
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("BSSID", item.BSSID))
                    status.text = "تم نسخ BSSID للشبكة المخفية."
                } else builder.setPositiveButton("إغلاق", null)
                builder.show()
            }.setNegativeButton("إغلاق", null).setNeutralButton("تحديث") { _, _ -> scan() }.show()
    }
    private fun requestWifiConnection(ssid: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            status.text = "يتطلب طلب الاتصال المباشر Android 10 أو أحدث. افتح إعدادات Wi-Fi لاختيار الشبكة."
            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
            return
        }
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            requestedNetworkCallback?.let { oldCallback ->
                try { cm.unregisterNetworkCallback(oldCallback) } catch (_: Exception) { }
            }
            val specifier = WifiNetworkSpecifier.Builder().setSsid(ssid).build()
            val request = android.net.NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .setNetworkSpecifier(specifier)
                .build()
            status.text = "نطلب الاتصال بـ " + ssid + ". وافق على نافذة Android إذا ظهرت."
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    runOnUiThread {
                        status.text = "تم الاتصال بالشبكة المختارة: " + ssid + ". جارٍ فحص صفحة الدخول..."
                        updateConnectionIndicator()
                        openPortal(network)
                    }
                }
                override fun onUnavailable() {
                    runOnUiThread { status.text = "لم يتم الاتصال بالشبكة المختارة. ربما رُفض الطلب أو لم تعد متاحة." }
                }
                override fun onLost(network: Network) {
                    runOnUiThread {
                        status.text = "انقطع الاتصال بالشبكة المطلوبة."
                        updateConnectionIndicator()
                    }
                }
            }
            requestedNetworkCallback = callback
            cm.requestNetwork(request, callback, 30000)
        } catch (e: Exception) {
            status.text = "تعذر طلب الاتصال: " + (e.localizedMessage ?: "خطأ غير معروف")
            try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (_: Exception) { }
        }
    }
    override fun onResume() {
        super.onResume()
        if (::wifi.isInitialized && permitted()) {
            // A process restart must not make the UI claim that a stopped service is active.
            if (!WifiScanService.isRunning && prefs.getBoolean("monitor_enabled", false)) {
                prefs.edit().putBoolean("monitor_enabled", false).apply()
            }
            updateMonitorButton()
            render()
            checkConnection()
            updateConnectionIndicator()
        }
    }

    private fun updateConnectionIndicator() {
        if (!::connectedName.isInitialized || !::signalGauge.isInitialized || !::signalText.isInitialized) return
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val active = cm.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                connectedName.text = "غير متصل بشبكة Wi-Fi"
                signalGauge.setDbm(null)
                signalText.text = "قوة الإشارة: لا توجد إشارة"
                return
            }
            val ssid = currentSsid() ?: "اسم الشبكة غير متاح"
            val rssi = try { wifi.connectionInfo.rssi } catch (_: Exception) { -100 }
            val level = if (rssi <= -100) 0 else if (rssi >= -50) 4 else ((rssi + 100) / 12.5).toInt().coerceIn(0, 4)
            val state = when {
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) -> "متصل • يتطلب تسجيل الدخول"
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) -> "متصل بالإنترنت"
                else -> "متصل • يجري التحقق من الإنترنت"
            }
            connectedName.text = state + "\nالشبكة: " + ssid
            signalGauge.setDbm(if (rssi <= -100) null else rssi)
            val levels = listOf("ضعيفة جداً", "ضعيفة", "متوسطة", "جيدة", "ممتازة")
            signalText.text = "قوة الإشارة: " + levels[level] + "  • اضغط لفتح صفحة الشبكة"
        } catch (_: Exception) {
            connectedName.text = "تعذر قراءة حالة اتصال Wi-Fi"
            signalGauge.setDbm(null)
            signalText.text = "قوة الإشارة غير متاحة"
        }
    }

    private fun openConnectedNetworkPage() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        if (active != null && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
            val ssid = currentSsid()
            val systemId = if (!ssid.isNullOrBlank())
                NetworkDatabase.getInstance(this).getAccessPointSystemId(ssid, currentBssid()) else null
            val db = NetworkDatabase.getInstance(this)
            val system = systemId?.let { id -> db.getNetworkSystems().firstOrNull { it.id == id } }
            val rootUrl = systemId?.let { db.getLatestPortalUrl(it) }?.let(::portalRootUrl)
                ?: system?.portalHost?.let { portalRootUrl("http://$it/") }
            if (rootUrl.isNullOrBlank()) {
                status.text = "جارٍ اكتشاف عنوان الصفحة الرئيسية للبوابة..."
                openPortal(active)
                return
            }
            status.text = "جارٍ فتح الصفحة الرئيسية للبوابة..."
            openPortalHome(active, rootUrl, null)
        } else {
            status.text = "لا يوجد اتصال Wi-Fi نشط. اختر الشبكة أولاً."
        }
    }

    /** Converts a detected login/landing URL to the portal site's root URL. */
    private fun portalRootUrl(rawUrl: String): String? = try {
        val uri = Uri.parse(rawUrl.trim())
        val scheme = uri.scheme?.lowercase()
        val host = uri.host
        if ((scheme != "http" && scheme != "https") || host.isNullOrBlank()) null
        else Uri.Builder().scheme(scheme).encodedAuthority(uri.encodedAuthority)
            .encodedPath("/").build().toString()
    } catch (_: Exception) { null }

    /**
     * Opens the portal root in an in-app WebView. When a card is supplied, it fills
     * exactly one visible, enabled form field and never submits the form.
     */
    private fun openPortalHome(network: Network, rootUrl: String, cardNumber: String?) {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val previousNetwork = cm.activeNetwork
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !cm.bindProcessToNetwork(network)) {
            status.text = "تعذر توجيه صفحة البوابة عبر اتصال Wi-Fi الحالي."
            return
        }
        val webView = android.webkit.WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            setBackgroundColor(android.graphics.Color.WHITE)
            webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: android.webkit.WebView, url: String) {
                    super.onPageFinished(view, url)
                    if (cardNumber.isNullOrBlank()) return
                    val quoted = org.json.JSONObject.quote(cardNumber)
                    val script = """
                        (function () {
                          if (window.__wifiCardFillResult) return window.__wifiCardFillResult;
                          const candidates = Array.from(document.querySelectorAll('input, textarea'))
                            .filter(el => {
                              const type = (el.getAttribute('type') || 'text').toLowerCase();
                              const excluded = ['hidden','submit','button','checkbox','radio','file','image','reset'];
                              const rect = el.getBoundingClientRect();
                              const style = window.getComputedStyle(el);
                              return !excluded.includes(type) && !el.disabled && !el.readOnly &&
                                rect.width > 0 && rect.height > 0 &&
                                style.visibility !== 'hidden' && style.display !== 'none';
                            });
                          if (candidates.length !== 1) {
                            window.__wifiCardFillResult = candidates.length === 0 ? 'no_field' : 'ambiguous';
                            return window.__wifiCardFillResult;
                          }
                          const field = candidates[0];
                          const value = $quoted;
                          const proto = field.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                          const setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                          if (setter) setter.call(field, value); else field.value = value;
                          field.dispatchEvent(new Event('input', { bubbles: true }));
                          field.dispatchEvent(new Event('change', { bubbles: true }));
                          field.focus();
                          window.__wifiCardFillResult = 'filled';
                          return 'filled';
                        })();
                    """.trimIndent()
                    view.evaluateJavascript(script) { result ->
                        runOnUiThread {
                            status.text = when (result?.trim('"')) {
                                "filled" -> "تمت تعبئة رقم الكرت في خانة الصفحة. راجع الرقم ثم اضغط تسجيل الدخول بنفسك."
                                "ambiguous" -> "ظهرت عدة خانات إدخال؛ لم يضع التطبيق الكرت في خانة غير مؤكدة. اختر الخانة المناسبة وأدخل الرقم يدوياً."
                                "no_field" -> "لم تظهر خانة إدخال واحدة واضحة في الصفحة الحالية. لم يتم إرسال الكرت."
                                else -> "فُتحت الصفحة الرئيسية. إذا لم يظهر الرقم تلقائياً، تحقق من الصفحة وأدخل الرقم يدوياً."
                            }
                        }
                    }
                }
            }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (cardNumber.isNullOrBlank()) "الصفحة الرئيسية للشبكة" else "تعبئة كرت الإنترنت")
            .setView(webView, 0, 0, 0, 0)
            .setNegativeButton("إغلاق") { _, _ -> webView.stopLoading(); webView.destroy() }
            .create()
        dialog.setOnDismissListener {
            webView.stopLoading()
            webView.destroy()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) cm.bindProcessToNetwork(previousNetwork)
        }
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.96).toInt(),
            (resources.displayMetrics.heightPixels * 0.88).toInt()
        )
        webView.loadUrl(rootUrl)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun currentGatewayIp(): String? = try {
        val raw = wifi.dhcpInfo.gateway
        if (raw == 0) null else java.net.InetAddress.getByAddress(byteArrayOf(
            raw.toByte(), (raw shr 8).toByte(), (raw shr 16).toByte(), (raw shr 24).toByte()
        )).hostAddress
    } catch (_: Exception) { null }

    private fun currentSsid(): String? = try {
        wifi.connectionInfo.ssid.trim('"').takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    } catch (_: Exception) { null }

    private fun currentBssid(): String? = try {
        wifi.connectionInfo.bssid?.takeIf { it.isNotBlank() && it != "02:00:00:00:00:00" }
    } catch (_: Exception) { null }

    private fun observeConnectedNetwork(portalHost: String?, portalUrl: String? = null, pageFingerprint: String? = null) {
        try {
            val ssid = currentSsid() ?: return
            val bssid = currentBssid()
            val gateway = currentGatewayIp()
            val db = NetworkDatabase.getInstance(this)
            db.recordAccessPoint(null, ssid, bssid, wifi.connectionInfo.frequency)
            val manuallyLinkedId = db.getAccessPointSystemId(ssid, bssid)
            if (manuallyLinkedId != null && !portalHost.isNullOrBlank()) {
                db.updateSystemEvidence(manuallyLinkedId, portalHost = portalHost, gatewayIp = gateway, fingerprint = pageFingerprint)
            }
            val evidence = NetworkIdentityMatcher.Evidence(portalHost = portalHost, gatewayIp = gateway, pageFingerprint = pageFingerprint)
            val best = NetworkIdentityMatcher.findBest(db.getNetworkSystems(), evidence)
            val strongId = best?.takeIf { it.confidence == NetworkIdentityMatcher.Confidence.STRONG }?.system?.id
            // A manual link is explicit user confirmation and is trusted for this AP only.
            val trustedSystemId = strongId ?: manuallyLinkedId
            if (strongId != null) {
                db.attachAccessPointToSystem(ssid, bssid, strongId)
                status.text = "تم التعرف بدرجة قوية على منظومة: ${best?.system?.name ?: "منظومة محفوظة"}."
            } else if (manuallyLinkedId != null) {
                status.text = "تم التعرف على المنظومة عبر الربط اليدوي الذي أكدته سابقاً."
            } else if (best?.confidence == NetworkIdentityMatcher.Confidence.POSSIBLE) {
                status.text = "منظومة محتملة: ${best?.system?.name ?: "غير معروفة"}. لن نستخدم كرتاً قبل التأكيد."
            }
            db.recordObservation(trustedSystemId, ssid, bssid, gateway, null, portalHost, null,
                listOfNotNull(portalHost, gateway).joinToString("|").takeIf { it.isNotBlank() })
            if (!portalHost.isNullOrBlank() && trustedSystemId != null) {
                db.savePortalProfile(trustedSystemId, portalUrl, portalHost, pageFingerprint)
                offerSavedCard(trustedSystemId)
            }
        } catch (e: Exception) {
            status.text = "تعذر حفظ بيانات الشبكة محلياً: ${e.localizedMessage}"
        }
    }


    /** Offers a locally decrypted card only after a strong match or explicit manual AP link. */
    private fun offerSavedCard(systemId: Long) {
        val db = NetworkDatabase.getInstance(this)
        val cards = db.getSavedCardsForSystem(systemId)
        if (cards.isEmpty()) return
        val labels = cards.map { "${it.label} • ${it.status}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("كرت محفوظ لهذه المنظومة")
            .setMessage("تم التعرف على المنظومة. اختر الكرت لعرضه؛ لن يتم إدخاله أو إرساله تلقائياً.")
            .setItems(labels) { _, index ->
                val selected = cards[index]
                try {
                    val number = db.readCard(selected.id)
                    if (number.isNullOrBlank()) {
                        status.text = "تعذر فك تشفير الكرت على هذا الهاتف."
                    } else {
                        // Displaying or copying a card does not prove that it was used successfully.
                        AlertDialog.Builder(this)
                            .setTitle(selected.label)
                            .setMessage("رقم الكرت:\n$number\n\nانسخه وأدخله بنفسك في صفحة البوابة.")
                            .setPositiveButton("نسخ الرقم") { _, _ ->
                                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Internet card", number))
                                status.text = "تم نسخ الكرت إلى الحافظة. احرص على عدم مشاركته."
                            }
                            .setNegativeButton("إغلاق", null)
                            .show()
                    }
                } catch (e: Exception) {
                    status.text = "فشل فك تشفير الكرت: ${e.localizedMessage}"
                }
            }
            .setNegativeButton("ليس الآن", null)
            .show()
    }

    private fun saveCurrentSystem() {
        val ssid = currentSsid()
        if (ssid == null) { status.text = "اتصل بشبكة Wi-Fi أولاً ثم احفظ منظومتها."; return }
        val nameInput = EditText(this).apply { hint = "اسم المنظومة"; setText(ssid) }
        AlertDialog.Builder(this)
            .setTitle("حفظ منظومة الإنترنت")
            .setMessage("سيتم إنشاء هوية مستقلة للمنظومة وربط نقطة البث الحالية بها.")
            .setView(nameInput)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ") { _, _ ->
                try {
                    val db = NetworkDatabase.getInstance(this)
                    val gateway = currentGatewayIp()
                    val id = db.createNetworkSystem(nameInput.text.toString(), gatewayIp = gateway)
                    db.recordAccessPoint(id, ssid, currentBssid(), wifi.connectionInfo.frequency)
                    db.recordObservation(id, ssid, currentBssid(), gateway, null, null, null, gateway)
                    status.text = "حُفظت المنظومة محلياً. يمكن إضافة نقاط بث أخرى بعد فحص مؤشرات الشبكة."
                } catch (e: Exception) { status.text = "تعذر حفظ المنظومة: ${e.localizedMessage}" }
            }.show()
    }

    private fun checkConnection() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return
        val capabilities = cm.getNetworkCapabilities(network) ?: return
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
        val db = try { NetworkDatabase.getInstance(this) } catch (_: Exception) { null }
        if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
            val ssid = currentSsid()
            if (!ssid.isNullOrBlank()) {
                prefs.edit().putStringSet("portals", portals + ssid).apply()
                db?.recordEvent("portal_detected", "تم اكتشاف بوابة دخول على شبكة Wi-Fi")
                status.text = "اكتُشفت بوابة دخول. اضغط «فتح صفحة تسجيل الدخول» عندما تريد فتحها."
            }
        } else if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            // Validated means Android verified Internet access. It does NOT expose the
            // voucher/card number or prove which credential created the session.
            observeConnectedNetwork(null)
            currentSsid()?.takeIf { it.isNotBlank() }?.let { trustedSsid ->
                val known = prefs.getStringSet("trusted_direct_open_ssids", emptySet())?.toSet() ?: emptySet()
                prefs.edit().putStringSet("trusted_direct_open_ssids", known + trustedSsid).apply()
            }
            db?.recordEvent("session_validated", "اتصال Wi-Fi لديه إنترنت صالح وفق فحص Android")
            status.text = "جلسة الإنترنت صالحة حالياً. رقم الكرت غير مكشوف لنظام Android؛ يمكن حفظه يدوياً إذا كان معروفاً."
        } else {
            status.text = "متصل بشبكة Wi-Fi، لكن Android لم يؤكد صلاحية الإنترنت بعد."
        }
    }

    private fun showAccessPointManager() {
        val db = NetworkDatabase.getInstance(this)
        val points = db.getAccessPoints()
        if (points.isEmpty()) { status.text = "لا توجد نقاط بث مسجلة بعد."; return }
        val labels = points.map { p ->
            p.ssid + " • " + (p.bssid ?: "BSSID غير متاح") + " • " +
                (if (p.favorite) "مفضلة " else "") + (if (p.blocked) "محظورة" else "")
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("نقاط البث المسجلة")
            .setItems(labels) { _, index ->
                val point = points[index]
                val actions = arrayOf(
                    if (point.favorite) "إزالة من المفضلة" else "إضافة للمفضلة",
                    if (point.blocked) "إلغاء الحظر" else "حظر الشبكة"
                )
                AlertDialog.Builder(this).setTitle(point.ssid).setItems(actions) { _, action ->
                    if (action == 0) db.setAccessPointFlags(point.id, favorite = !point.favorite)
                    else db.setAccessPointFlags(point.id, blocked = !point.blocked)
                    db.recordEvent("access_point_flags", "تم تعديل المفضلة أو الحظر لنقطة بث")
                    render()
                    status.text = "تم تحديث إعدادات نقطة البث."
                }.setNegativeButton("إلغاء", null).show()
            }.setNegativeButton("إغلاق", null).show()
    }

    private fun exportReport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/csv"
            putExtra(Intent.EXTRA_TITLE, "wifi-network-report.csv")
        }
        startActivityForResult(intent, 81)
    }

    @Deprecated("Deprecated API retained for device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == 82) pendingBackupPassphrase = null
            return
        }
        val uri = data?.data ?: run {
            if (requestCode == 82) pendingBackupPassphrase = null
            return
        }
        try {
            when (requestCode) {
                81 -> {
                    val db = NetworkDatabase.getInstance(this)
                    val systems = db.getNetworkSystems()
                    contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { out ->
                        out.write("type,value,system,bssid,status,timestamp\n")
                        db.getAccessPoints().forEach { point ->
                            val system = systems.firstOrNull { it.id == point.systemId }?.name ?: ""
                            val state = if (point.blocked) "blocked" else if (point.favorite) "favorite" else "normal"
                            out.write("access_point," + csvField(point.ssid) + "," + csvField(system) + "," +
                                csvField(point.bssid ?: "") + "," + csvField(state) + "," + point.lastSeen + "\n")
                        }
                        db.getEvents().forEach { event ->
                            out.write("event," + csvField(event.first) + ",,,," + event.second + "\n")
                        }
                    } ?: throw IllegalStateException("تعذر فتح ملف التصدير")
                    status.text = "تم تصدير التقرير بصيغة CSV."
                }
                82 -> {
                    val passphrase = pendingBackupPassphrase ?: throw IllegalStateException("عبارة مرور النسخة غير متاحة.")
                    val encrypted = SecureBackup.encrypt(NetworkDatabase.getInstance(this).exportBackupJson(), passphrase)
                    contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use { it.write(encrypted) }
                        ?: throw IllegalStateException("تعذر إنشاء ملف النسخة الاحتياطية.")
                    pendingBackupPassphrase = null
                    status.text = "تم إنشاء نسخة احتياطية مشفرة. احتفظ بعبارة المرور؛ لا يمكن استعادتها بدونها."
                }
                83 -> {
                    val encrypted = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: throw IllegalStateException("تعذر قراءة ملف النسخة الاحتياطية.")
                    promptRestorePassphrase(encrypted)
                }
            }
        } catch (e: Exception) {
            pendingBackupPassphrase = null
            status.text = "تعذرت العملية: ${e.localizedMessage}"
        }
    }

    private fun startBackupFlow() {
        val pass = EditText(this).apply {
            hint = "عبارة مرور قوية (10 أحرف على الأقل)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val confirm = EditText(this).apply {
            hint = "تأكيد عبارة المرور"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val box = LinearLayout(this).apply {
            orientation = 1
            setPadding(32, 8, 32, 0)
            addView(pass)
            addView(confirm)
        }
        AlertDialog.Builder(this).setTitle("نسخة احتياطية مشفرة")
            .setMessage("تُشفّر بيانات المنظومات ونقاط البث والكروت بكلمة مرور. أرقام الكروت لا تحفظ مكشوفة في الملف.")
            .setView(box).setNegativeButton("إلغاء", null)
            .setPositiveButton("متابعة") { _, _ ->
                val first = pass.text.toString()
                if (first.length < 10 || first != confirm.text.toString()) {
                    status.text = "عبارة المرور قصيرة أو غير متطابقة."
                    return@setPositiveButton
                }
                pendingBackupPassphrase = first
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "wifi-manager-backup.json")
                }
                startActivityForResult(intent, 82)
            }.show()
    }

    private fun startRestoreFlow() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        startActivityForResult(intent, 83)
    }

    private fun promptRestorePassphrase(encrypted: String) {
        val input = EditText(this).apply {
            hint = "عبارة مرور النسخة الاحتياطية"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this).setTitle("استعادة النسخة الاحتياطية")
            .setMessage("سيتم استبدال البيانات المحلية الحالية ببيانات النسخة. أنشئ نسخة حالية أولاً إذا أردت الاحتفاظ بها.")
            .setView(input).setNegativeButton("إلغاء", null)
            .setPositiveButton("فك التشفير والاستعادة") { _, _ ->
                try {
                    val json = SecureBackup.decrypt(encrypted, input.text.toString())
                    if (prefs.getBoolean("monitor_enabled", false)) stopMonitor()
                    NetworkDatabase.getInstance(this).restoreBackupJson(json)
                    NetworkDatabase.getInstance(this).recordEvent("backup_restored", "تمت استعادة نسخة مشفرة محلياً")
                    status.text = "تمت الاستعادة وإعادة تشفير الكروت بمفتاح Android Keystore لهذا الهاتف."
                    render()
                } catch (e: Exception) {
                    status.text = "فشلت الاستعادة. تحقق من عبارة المرور وسلامة الملف: ${e.localizedMessage}"
                }
            }.show()
    }

    private fun csvField(value: String): String = "\"" + csv(value) + "\""

    private fun csv(value: String): String =
        value.replace("\"", "\"\"").replace("\n", " ").replace("\r", " ")

    private fun showSavedCards() {
        val db = try { NetworkDatabase.getInstance(this) } catch (e: Exception) {
            status.text = "تعذر فتح قاعدة بيانات الكروت: " + (e.localizedMessage ?: "خطأ غير معروف")
            return
        }
        val allCards = try { db.getSavedCards() } catch (e: Exception) {
            status.text = "تعذر تحميل الكروت المحفوظة: " + (e.localizedMessage ?: "خطأ في قاعدة البيانات")
            return
        }
        if (allCards.isEmpty()) {
            status.text = "لا توجد كروت محفوظة حتى الآن."
            return
        }
        val filters = arrayOf("الكل", "المستخدم حالياً", "جديد", "مستخدم سابقاً", "منتهي")
        val filterValues = arrayOf("all", "current", "new", "previously_used", "expired")
        fun openList(filterIndex: Int) {
            val cards = if (filterValues[filterIndex] == "all") allCards
                else allCards.filter { it.status == filterValues[filterIndex] ||
                    (filterValues[filterIndex] == "new" && (it.status == "saved" || it.status == "new")) }
            if (cards.isEmpty()) {
                AlertDialog.Builder(this).setTitle(filters[filterIndex])
                    .setMessage("لا توجد كروت في هذه الحالة.")
                    .setPositiveButton("رجوع") { _, _ -> showSavedCards() }.show()
                return
            }
            val labels = cards.map { card ->
                "${cardStatusLabel(card.status)}  •  ${card.label}  •  ${card.systemName}\n" +
                    "مرات الاستخدام المؤكد: ${card.usageCount}  •  آخر استخدام: ${card.lastUsedAt?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "—"}"
            }.toTypedArray()
            AlertDialog.Builder(this).setTitle("إدارة الكروت — ${filters[filterIndex]}")
                .setItems(labels) { _, index -> openCardDetails(db, cards[index]) }
                .setNeutralButton("تصفية") { _, _ ->
                    AlertDialog.Builder(this).setTitle("تصفية الكروت")
                        .setSingleChoiceItems(filters, filterIndex) { dialog, which ->
                            dialog.dismiss()
                            openList(which)
                        }.setNegativeButton("إغلاق", null).show()
                }
                .setNegativeButton("إغلاق", null).show()
        }
        openList(0)
    }

    private fun cardStatusLabel(status: String): String = when (status) {
        "current" -> "🟢 المستخدم حالياً"
        "previously_used" -> "⚪ مستخدم سابقاً"
        "expired" -> "🔴 منتهي"
        else -> "🔵 جديد"
    }

    private fun openCardDetails(db: NetworkDatabase, card: NetworkDatabase.SavedCardSummary) {
        try {
            val number = db.readCard(card.id)
            if (number.isNullOrBlank()) {
                status.text = "تعذر فك تشفير الكرت. تحقق من سلامة مفتاح الهاتف."
                return
            }
            val detailsView = LinearLayout(this).apply {
                orientation = 1
                setPadding(dp(20), dp(8), dp(20), dp(8))
                addView(TextView(this@MainActivity).apply {
                    text = "المنظومة: ${card.systemName}\\nالحالة: ${cardStatusLabel(card.status)}\\n" +
                        "مرات الاستخدام المؤكد: ${card.usageCount}\\n" +
                        "آخر استخدام: ${card.lastUsedAt?.let { java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it)) } ?: "لم يُسجل"}"
                    textSize = 14f
                    setTextColor(0xFF40566B.toInt())
                })
                addView(TextView(this@MainActivity).apply {
                    text = "رقم الكرت: $number"
                    textSize = 19f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setTextColor(0xFF0B3158.toInt())
                    setPadding(0, dp(18), 0, dp(8))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { openSavedCardInPortal(db, card, number) }
                })
                addView(TextView(this@MainActivity).apply {
                    text = "اضغط على رقم الكرت لفتح الصفحة الرئيسية لهذه المنظومة وتعبئة الخانة تلقائياً. لن يتم الضغط على تسجيل الدخول نيابةً عنك."
                    textSize = 12f
                    setTextColor(0xFF52677A.toInt())
                })
            }
            AlertDialog.Builder(this).setTitle(card.label).setView(detailsView)
                .setPositiveButton("نسخ رقم الكرت") { _, _ ->
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Internet card", number))
                    status.text = "تم نسخ رقم الكرت إلى الحافظة."
                }
                .setItems(arrayOf("تأكيد: مستخدم حالياً", "تأكيد: مستخدم سابقاً", "تأكيد: منتهي", "حذف الكرت")) { _, selected ->
                    when (selected) {
                        0, 1 -> AlertDialog.Builder(this)
                            .setTitle("تأكيد حالة الكرت")
                            .setMessage(if (selected == 0)
                                "هل تأكدت من أن هذا الكرت هو الذي أنشأ جلسة الإنترنت الحالية؟ لن يتم اعتباره حالياً دون تأكيدك."
                                else "هل تأكدت أن هذا الكرت استُخدم سابقاً؟")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("تأكيد") { _, _ ->
                                db.confirmCardUsed(card.id, current = selected == 0)
                                db.recordEvent("card_status_confirmed", if (selected == 0)
                                    "أكد المستخدم أن كرتاً محفوظاً هو المستخدم حالياً" else "أكد المستخدم استخدام كرت محفوظ سابقاً")
                                status.text = "تم تحديث حالة الكرت بناءً على تأكيدك."
                                showSavedCards()
                            }.show()
                        2 -> AlertDialog.Builder(this).setTitle("تأكيد انتهاء الكرت")
                            .setMessage("لا تختَر هذه الحالة إلا بعد أن تؤكد بوابة الشبكة أن الكرت منتهي الصلاحية.")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("تأكيد الانتهاء") { _, _ ->
                                db.confirmCardExpired(card.id)
                                db.recordEvent("card_expiry_confirmed", "أكد المستخدم انتهاء كرت بعد تحقق من البوابة")
                                status.text = "تم تسجيل الكرت كمنتهي بناءً على تأكيدك."
                                showSavedCards()
                            }.show()
                        3 -> AlertDialog.Builder(this).setTitle("حذف الكرت")
                            .setMessage("سيتم حذف النسخة المشفرة من هذا الهاتف نهائياً.")
                            .setNegativeButton("إلغاء", null)
                            .setPositiveButton("حذف") { _, _ ->
                                db.deleteCard(card.id)
                                db.recordEvent("card_deleted", "حُذف كرت محفوظ محلياً")
                                status.text = "تم حذف الكرت المحفوظ."
                                showSavedCards()
                            }.show()
                    }
                }.setNegativeButton("رجوع") { _, _ -> showSavedCards() }.show()
        } catch (e: Exception) {
            status.text = "تعذر قراءة الكرت: ${e.localizedMessage}"
        }
    }

    private fun openSavedCardInPortal(db: NetworkDatabase, card: NetworkDatabase.SavedCardSummary, number: String) {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        if (active == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            status.text = "اتصل أولاً بشبكة Wi-Fi التابعة لمنظومة «${card.systemName}»، ثم اضغط رقم الكرت."
            return
        }
        val ssid = currentSsid()
        val systemId = db.getCardSystemId(card.id)
        if (systemId == null) {
            status.text = "تعذر تحديد المنظومة المرتبطة بهذا الكرت."
            return
        }
        if (ssid.isNullOrBlank() || db.getAccessPointSystemId(ssid, currentBssid()) != systemId) {
            status.text = "لم يتم التأكد أن الشبكة الحالية تابعة لمنظومة «${card.systemName}». اربط نقطة البث بالمنظومة أو اتصل بنقطة بث مسجلة لها أولاً."
            return
        }
        val rootUrl = db.getLatestPortalUrl(systemId)?.let(::portalRootUrl)
            ?: db.getNetworkSystems().firstOrNull { it.id == systemId }?.portalHost?.let { portalRootUrl("http://$it/") }
        if (rootUrl.isNullOrBlank()) {
            status.text = "جارٍ اكتشاف الصفحة الرئيسية لمنظومة الكرت..."
            openPortal(active, number)
            return
        }
        openPortalHome(active, rootUrl, number)
    }

    private fun linkCurrentAccessPoint() {
        val ssid = currentSsid()
        if (ssid.isNullOrBlank()) {
            status.text = "اتصل بنقطة البث التي تريد ربطها أولاً."
            return
        }
        val db = NetworkDatabase.getInstance(this)
        val systems = db.getNetworkSystems()
        if (systems.isEmpty()) {
            status.text = "لا توجد منظومات محفوظة. احفظ منظومة أولاً."
            return
        }
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                systems.map { it.name })
        }
        AlertDialog.Builder(this)
            .setTitle("ربط نقطة بث بمنظومة")
            .setMessage("نقطة البث الحالية: $ssid\nسيتم ربطها بالمنظومة المختارة يدوياً.")
            .setView(selector)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("ربط") { _, _ ->
                try {
                    val chosen = systems[selector.selectedItemPosition]
                    db.recordAccessPoint(null, ssid, currentBssid(), wifi.connectionInfo.frequency)
                    db.attachAccessPointToSystem(ssid, currentBssid(), chosen.id)
                    db.recordEvent("access_point_linked", "تم ربط نقطة بث بمنظومة محفوظة يدوياً")
                    status.text = "تم ربط نقطة البث بالمنظومة: ${chosen.name}"
                } catch (e: Exception) {
                    status.text = "تعذر ربط نقطة البث: ${e.localizedMessage}"
                }
            }.show()
    }

    private fun saveCardManually() {
        val db = NetworkDatabase.getInstance(this)
        val systems = db.getNetworkSystems()
        if (systems.isEmpty()) {
            status.text = "احفظ منظومة الإنترنت الحالية أولاً، ثم أضف رقم الكرت."
            return
        }
        val labels = systems.map { it.name }.toTypedArray()
        val selector = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, labels)
        }
        val labelInput = EditText(this).apply { hint = "اسم اختياري للكرت (مثلاً: الأساسي)" }
        val cardInput = EditText(this).apply {
            hint = "رقم الكرت"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val content = LinearLayout(this).apply {
            orientation = 1
            setPadding(32, 8, 32, 0)
            addView(TextView(this@MainActivity).apply { text = "اختر منظومة الإنترنت" })
            addView(selector)
            addView(labelInput)
            addView(cardInput)
        }
        AlertDialog.Builder(this)
            .setTitle("حفظ كرت مشفر على الهاتف")
            .setMessage("يُحفظ الرقم محلياً باستخدام Android Keystore ولا يُرسل إلى أي خادم.")
            .setView(content)
            .setNegativeButton("إلغاء", null)
            .setPositiveButton("حفظ مشفر") { _, _ ->
                val number = cardInput.text.toString().trim()
                if (number.isBlank()) {
                    status.text = "لم يُحفظ الكرت: أدخل الرقم أولاً."
                } else {
                    try {
                        val savedId = db.saveCard(systems[selector.selectedItemPosition].id,
                            labelInput.text.toString(), number)
                        cardInput.text?.clear()
                        status.text = "تم حفظ الكرت مشفراً. لم يُعتبر مستخدماً حتى تأكيد نجاح تسجيل الدخول به."
                        db.recordEvent("card_saved", "تم حفظ كرت محلياً بموافقة المستخدم")
                        AlertDialog.Builder(this)
                            .setTitle("هل تم تسجيل الدخول بهذا الكرت؟")
                            .setMessage("إذا أدخلت هذا الرقم في صفحة بوابة الإنترنت وقبلته البوابة وأصبحت متصلاً، اختر «نعم، المستخدم حالياً». سيُنقل الكرت السابق للمنظومة نفسها إلى «مستخدم سابقاً».")
                            .setPositiveButton("نعم، المستخدم حالياً") { _, _ ->
                                db.confirmCardUsed(savedId, current = true)
                                db.recordEvent("card_status_confirmed", "أكد المستخدم نجاح تسجيل الدخول بالكرت المحفوظ حديثاً")
                                status.text = "تم تعيين الكرت الجديد كمستخدم حالياً وتحديث حالة الكرت السابق."
                                showSavedCards()
                            }
                            .setNegativeButton("ليس بعد") { _, _ ->
                                status.text = "بقي الكرت بحالة جديد حتى تؤكد نجاح تسجيل الدخول به."
                                showSavedCards()
                            }.show()
                    } catch (e: Exception) {
                        status.text = "تعذر حفظ الكرت: ${e.localizedMessage}"
                    }
                }
            }.show()
    }

    private fun openPortal(network: Network, cardNumber: String? = null) {
        if (portalLookupInProgress) {
            status.text = "يجري بالفعل فحص صفحة تسجيل الدخول. لن نفتح نافذة أخرى."
            return
        }
        portalLookupInProgress = true
        Thread {
            // A 204 response means the probe reached the Internet normally; it is not a login page.
            // Only redirects or an HTML page that clearly looks like a captive login are candidates.
            fun inspect(url: String): String? {
                var connection: HttpURLConnection? = null
                return try {
                    connection = network.openConnection(URL(url)) as HttpURLConnection
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000
                    val code = connection.responseCode
                    if (code in 300..399) {
                        val location = connection.getHeaderField("Location") ?: return null
                        val target = URL(URL(url), location).toString()
                        if (target.startsWith("http://") || target.startsWith("https://")) target else null
                    } else if (code in 200..299 &&
                        (connection.contentType ?: "").contains("text/html", ignoreCase = true)) {
                        val stream = connection.inputStream
                        val body = stream.bufferedReader(Charsets.UTF_8).use { it.readText().take(12000) }.lowercase()
                        val loginClues = listOf("name=\"username\"", "name=\"password\"", "type=\"password\"",
                            "hotspot", "voucher", "تسجيل الدخول", "رقم الكرت", "كلمة المرور", "login")
                        if (body.contains("<form") && loginClues.any { body.contains(it) }) url else null
                    } else null
                } catch (_: Exception) { null }
                finally { connection?.disconnect() }
            }

            val probeUrls = listOf(
                "http://connectivitycheck.gstatic.com/generate_204",
                "http://clients3.google.com/generate_204"
            )
            var detectedPortalUrl: String? = null
            for (probe in probeUrls) {
                detectedPortalUrl = inspect(probe)
                if (detectedPortalUrl != null) break
            }

            val knownPortalUrl = try {
                val ssid = currentSsid()
                val bssid = currentBssid()
                val systemId = if (!ssid.isNullOrBlank())
                    NetworkDatabase.getInstance(this).getAccessPointSystemId(ssid, bssid) else null
                systemId?.let { NetworkDatabase.getInstance(this).getLatestPortalUrl(it) }
            } catch (_: Exception) { null }

            // Probe the gateway only as a last resort, and accept it only when its HTML
            // contains a login form. Never open a router/admin page merely because it is the gateway.
            val gatewayCandidate = currentGatewayIp()?.let { "http://$it/" }
            val gatewayPortalUrl = if (gatewayCandidate != null) inspect(gatewayCandidate) else null
            // Open the portal site's root; the network handles redirects to voucher details.
            val portalUrl = (detectedPortalUrl ?: knownPortalUrl ?: gatewayPortalUrl)?.let(::portalRootUrl)
            val host = try { portalUrl?.let { Uri.parse(it).host } } catch (_: Exception) { null }
            val pageHash = if (portalUrl != null) try {
                val page = network.openConnection(URL(portalUrl)) as HttpURLConnection
                page.instanceFollowRedirects = true
                page.connectTimeout = 5000
                page.readTimeout = 5000
                try {
                    val stream = if (page.responseCode >= 400) page.errorStream else page.inputStream
                    val bytes = java.io.ByteArrayOutputStream()
                    stream?.use { input ->
                        val buffer = ByteArray(2048)
                        var remaining = 16384
                        while (remaining > 0) {
                            val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                            if (count <= 0) break
                            bytes.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                    MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
                        .joinToString("") { "%02x".format(it) }
                } finally { page.disconnect() }
            } catch (_: Exception) { null } else null

            runOnUiThread {
                portalLookupInProgress = false
                if (portalUrl != null) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (cardNumber.isNullOrBlank() && lastPortalLaunchUrl == portalUrl && now - lastPortalLaunchAt < 8000L) {
                        status.text = "صفحة تسجيل الدخول فُتحت للتو. لن نكرر فتحها."
                        return@runOnUiThread
                    }
                    lastPortalLaunchUrl = portalUrl
                    lastPortalLaunchAt = now
                    observeConnectedNetwork(host, portalUrl, pageHash)
                    status.text = if (cardNumber.isNullOrBlank())
                        "تم تحديد الصفحة الرئيسية للبوابة. جارٍ فتحها مرة واحدة..."
                    else "تم تحديد الصفحة الرئيسية للمنظومة. جارٍ فتحها وتعبئة الكرت..."
                    openPortalHome(network, portalUrl, cardNumber)
                } else {
                    val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
                    val captive = cm.getNetworkCapabilities(network)
                        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
                    status.text = if (captive)
                        "Android أكد وجود بوابة دخول، لكن تعذر استخراج رابطها. افتح إشعار تسجيل الدخول الخاص بالشبكة من النظام."
                    else
                        "لم تُكتشف صفحة تسجيل دخول موثوقة. لم نفتح لوحة الراوتر أو إعدادات Wi-Fi."
                }
            }
        }.start()
    }

    private inner class SignalGaugeView(context: Context) : android.view.View(context) {
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(5).toFloat()
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val number = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF123B61.toInt()
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        }
        private val unit = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF718398.toInt()
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = dp(9).toFloat()
        }
        private var dbm: Int? = null

        fun setDbm(value: Int?) {
            dbm = value
            invalidate()
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val side = minOf(width, height).toFloat()
            val stroke = ring.strokeWidth
            val inset = stroke + dp(3)
            val bounds = android.graphics.RectF(inset, inset, side - inset, side - inset)
            ring.color = 0xFFDCE6EF.toInt()
            canvas.drawArc(bounds, 0f, 360f, false, ring)
            val value = dbm
            if (value != null) {
                val normalized = ((value + 100f) / 50f).coerceIn(0f, 1f)
                ring.color = when {
                    value >= -55 -> 0xFF16A36A.toInt()
                    value >= -67 -> 0xFF4AAB70.toInt()
                    value >= -80 -> 0xFFE5A52F.toInt()
                    else -> 0xFFD65B55.toInt()
                }
                canvas.drawArc(bounds, -90f, 360f * normalized, false, ring)
            }
            number.textSize = side * 0.25f
            val center = side / 2f
            canvas.drawText(value?.toString() ?: "—", center, center + number.textSize * 0.34f, number)
            canvas.drawText("dBm", center, center + number.textSize * 0.92f, unit)
        }
    }

    override fun onDestroy() {
        try { requestedNetworkCallback?.let { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } } catch (_: Exception) { }
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
        super.onDestroy()
    }
}