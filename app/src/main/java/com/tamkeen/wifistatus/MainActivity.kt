package com.tamkeen.wifistatus

import android.Manifest
import android.app.Activity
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
import android.view.ViewGroup
import android.widget.*
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var wifi: WifiManager
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private val prefs by lazy { getSharedPreferences("wifi_memory", MODE_PRIVATE) }
    private val portals get() = prefs.getStringSet("portals", emptySet()) ?: emptySet()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { render() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
        val root = LinearLayout(this).apply { orientation=1; setPadding(24,24,24,24); setBackgroundColor(0xFFF3F7FB.toInt()) }
        root.addView(TextView(this).apply { text="مدير الشبكات المفتوحة"; textSize=23f; gravity=Gravity.CENTER; setTextColor(0xFF0B3158.toInt()) }, lp())
        root.addView(TextView(this).apply { text="يراقب الشبكات المفتوحة ويقترحها على Android للاتصال التلقائي. شبكات الكروت المحفوظة تظهر أولاً حسب قوة الإشارة."; textSize=14f; gravity=Gravity.CENTER; setTextColor(0xFF40566B.toInt()) }, lp())
        status=TextView(this).apply { text="امنح الأذونات المطلوبة ثم شغّل المراقبة."; setPadding(0,12,0,12); setTextColor(0xFF40566B.toInt()) }; root.addView(status,lp())
        root.addView(Button(this).apply { text="تشغيل المراقبة التلقائية"; setOnClickListener { startMonitor() } },lp())
        root.addView(Button(this).apply { text="فحص الشبكات الآن"; setOnClickListener { scan() } },lp())
        root.addView(Button(this).apply { text="إعدادات Wi-Fi"; setOnClickListener { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } },lp())
        root.addView(TextView(this).apply { text="الشبكات المفتوحة القريبة"; textSize=18f; setTextColor(0xFF0B3158.toInt()); setPadding(0,16,0,8) },lp())
        list=LinearLayout(this).apply { orientation=1 }; root.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(ScrollView(this).apply { addView(root) })
        registerReceiver(receiver,IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        askPermissions()
    }
    private fun lp()=LinearLayout.LayoutParams(-1,-2)
    private fun askPermissions() {
        val p=mutableListOf<String>()
        if (Build.VERSION.SDK_INT>=23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)!=PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.NEARBY_WIFI_DEVICES)
        if (Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) p.add(Manifest.permission.POST_NOTIFICATIONS)
        if(p.isNotEmpty()) requestPermissions(p.toTypedArray(),7)
    }
    private fun permitted()=Build.VERSION.SDK_INT<23 || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
    private fun startMonitor() {
        if(!permitted()){askPermissions();return}
        if(!wifi.isWifiEnabled){startActivity(Intent(Settings.ACTION_WIFI_SETTINGS));status.text="فعّل Wi-Fi ثم ارجع.";return}
        val i=Intent(this,WifiScanService::class.java)
        try { if(Build.VERSION.SDK_INT>=26) startForegroundService(i) else startService(i); status.text="المراقبة تعمل في الخلفية." ; scan() }
        catch(e:Exception){status.text="تعذر تشغيل المراقبة: ${e.localizedMessage}"}
    }
    private fun scan(){ if(!permitted()){askPermissions();return}; try{wifi.startScan();render();status.text="تم طلب فحص الشبكات. قد يقيّد Android تكرار الفحص."}catch(e:Exception){status.text="تحقق من إذن الموقع وتشغيل خدمات الموقع."} }
    private fun open(s:ScanResult)=s.SSID.isNotBlank() && run {
        val c=s.capabilities?.uppercase() ?: ""
        !listOf("WEP","WPA","WPA2","WPA3","SAE","EAP","PSK","OWE").any{c.contains(it)}
    }
    private fun render(){
        if(!permitted())return
        val items=try{wifi.scanResults.filter{open(it)}.distinctBy{it.SSID}.sortedWith(compareByDescending<ScanResult>{portals.contains(it.SSID)}.thenByDescending{it.level})}catch(e:Exception){emptyList()}
        list.removeAllViews()
        if(items.isEmpty()){list.addView(TextView(this).apply{text="لا توجد شبكات مفتوحة ظاهرة حالياً.";setTextColor(0xFF40566B.toInt())});return}
        items.forEach { s ->
            val row=LinearLayout(this).apply{orientation=1;setPadding(12,10,12,10);setBackgroundColor(-1)}
            row.addView(TextView(this).apply{text="${s.SSID}  •  ${s.level} dBm";textSize=16f;setTextColor(0xFF0B3158.toInt())})
            row.addView(TextView(this).apply{text=if(portals.contains(s.SSID))"بوابة كرت محفوظة" else "شبكة مفتوحة غير مصنفة";setTextColor(0xFF52677A.toInt())})
            row.addView(Button(this).apply{text="اختيار الشبكة والاتصال";setOnClickListener{suggest(s.SSID)}})
            val lp=lp();lp.bottomMargin=8;list.addView(row,lp)
        }
    }
    private fun suggest(ssid:String){
        if(Build.VERSION.SDK_INT<29){status.text="الاتصال التلقائي بهذه الطريقة يتطلب Android 10 أو أحدث.";return}
        try{
            val s=WifiNetworkSuggestion.Builder().setSsid(ssid).setIsAppInteractionRequired(false).build()
            val r=wifi.addNetworkSuggestions(listOf(s))
            status.text=if(r==WifiManager.STATUS_NETWORK_SUGGESTIONS_SUCCESS)"أُرسلت الشبكة إلى Android. قد تظهر موافقة النظام أول مرة، والنظام يقرر الاتصال." else "رفض Android اقتراح الشبكة: $r"
        }catch(e:Exception){status.text="تعذر اقتراح الشبكة: ${e.localizedMessage}"}
    }
    override fun onResume(){super.onResume();if(::wifi.isInitialized&&permitted()){render();checkConnection()}}
    private fun checkConnection(){
        val cm=getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val n=cm.activeNetwork?:return
        val c=cm.getNetworkCapabilities(n)?:return
        if(!c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))return
        if(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)){
            val ssid=try{wifi.connectionInfo.ssid.trim('"')}catch(e:Exception){""}
            if(ssid.isNotBlank()&&ssid!="<unknown ssid>"){prefs.edit().putStringSet("portals",portals+ssid).apply();status.text="شبكة تحتاج كرت دخول: تم حفظها وترتيبها حسب الإشارة."; openPortal(n)}
        }else if(c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))status.text="متصل: الإنترنت يعمل."
    }
    private fun openPortal(n:Network){
        Thread{
            val probe="http://connectivitycheck.gstatic.com/generate_204";var c:HttpURLConnection?=null
            val u=try{
                c=n.openConnection(URL(probe)) as HttpURLConnection;c.instanceFollowRedirects=false;c.connectTimeout=4000;c.readTimeout=4000
                if(c.responseCode in 300..399)c.getHeaderField("Location")?.let{URL(URL(probe),it).toString()} else if(c.responseCode!=204)probe else null
            }catch(e:Exception){null}finally{c?.disconnect()}
            runOnUiThread{if(u!=null)try{startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(u)))}catch(e:Exception){}}
        }.start()
    }
    override fun onDestroy(){try{unregisterReceiver(receiver)}catch(e:Exception){};super.onDestroy()}
}
