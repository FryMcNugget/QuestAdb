package dev.questadb

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var address: TextView
    private lateinit var toggle: Button
    private lateinit var copy: Button
    private lateinit var help: TextView

    private val main = Handler(Looper.getMainLooper())
    private val nsd by lazy { getSystemService(NsdManager::class.java) }
    private var discovery: NsdManager.DiscoveryListener? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var discoveredPort: Int? = null
    private var copyText: String? = null

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (32 * resources.displayMetrics.density).toInt()
        status = TextView(this).apply { textSize = 26f }
        address = TextView(this).apply {
            textSize = 40f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, pad / 2, 0, pad / 2)
        }
        toggle = Button(this).apply { textSize = 20f; setOnClickListener { setWirelessAdb(!wirelessAdbOn()) } }
        copy = Button(this).apply {
            textSize = 20f
            text = "Copy address"
            setOnClickListener {
                copyText?.let {
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", it))
                    Toast.makeText(this@MainActivity, "Copied $it", Toast.LENGTH_SHORT).show()
                }
            }
        }
        help = TextView(this).apply { textSize = 18f; setPadding(0, pad / 2, 0, 0); setTextIsSelectable(true) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, pad, pad, pad)
            listOf(status, address, toggle, copy, help).forEach { addView(it) }
        })
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Settings.Global.getUriFor(ADB_WIFI), false, observer)
        startDiscovery()
        main.post(tick)
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        contentResolver.unregisterContentObserver(observer)
        stopDiscovery()
        super.onStop()
    }

    private fun granted() =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun wirelessAdbOn() = Settings.Global.getInt(contentResolver, ADB_WIFI, 0) == 1

    private fun setWirelessAdb(on: Boolean) {
        if (!granted()) return refresh()
        runCatching { Settings.Global.putInt(contentResolver, ADB_WIFI, if (on) 1 else 0) }
            .onFailure { Toast.makeText(this, "Could not change the setting: ${it.message}", Toast.LENGTH_LONG).show() }
        if (!on) discoveredPort = null
        refresh()
    }

    private fun ipv4(): String? {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val link = connectivity.getLinkProperties(connectivity.activeNetwork) ?: return null
        return link.linkAddresses.map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    private fun refresh() {
        val on = wirelessAdbOn()
        val ip = ipv4()
        if (!on) discoveredPort = null
        val port = discoveredPort
        toggle.isEnabled = granted()
        toggle.text = if (on) "Turn wireless debugging off" else "Turn wireless debugging on"
        status.text = when {
            !granted() -> "Needs a one-time permission"
            ip == null -> "Not connected to Wi-Fi"
            on -> "Wireless debugging is on"
            else -> "Wireless debugging is off"
        }
        copyText = if (on && ip != null && port != null) "$ip:$port" else null
        address.text = copyText ?: if (on && ip != null) "$ip:… finding port" else "—"
        copy.isEnabled = copyText != null
        help.text = when {
            !granted() -> "Plug the headset into a computer once and run:\n\n" +
                "adb shell pm grant dev.questadb android.permission.WRITE_SECURE_SETTINGS\n\n" +
                "The permission survives reboots."
            on -> "On the computer run\n  adb connect ${copyText ?: "<address>"}\n\n" +
                "Quest has no pairing screen, so a computer must have been allowed once over USB " +
                "(\"Always allow from this computer\"). The port changes each time wireless debugging is turned on."
            else -> "The first time on a network, the headset asks to allow wireless debugging there.\n" +
                "It turns itself off when the headset restarts or changes network."
        }
    }

    private fun startDiscovery() {
        multicast = getSystemService(WifiManager::class.java).createMulticastLock("questadb").apply {
            setReferenceCounted(false)
            acquire()
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onServiceFound(service: NsdServiceInfo) = resolve(service)
        }
        runCatching { nsd.discoverServices(TLS_SERVICE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onSuccess { discovery = listener }
    }

    @Suppress("DEPRECATION")
    private fun resolve(service: NsdServiceInfo) {
        runCatching {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE) main.postDelayed({ resolve(service) }, 500)
                }
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host?.hostAddress
                    main.post {
                        if (host != null && host == ipv4()) {
                            discoveredPort = info.port
                            refresh()
                        }
                    }
                }
            })
        }
    }

    private fun stopDiscovery() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discovery = null
        multicast?.release()
        multicast = null
    }

    private companion object {
        const val ADB_WIFI = "adb_wifi_enabled"
        const val TLS_SERVICE = "_adb-tls-connect._tcp"
    }
}
