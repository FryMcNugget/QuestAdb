package dev.questadb

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.util.concurrent.Executors

@Suppress("DEPRECATION")
class MainActivity : Activity() {
    private lateinit var column: LinearLayout
    private var pad = 0

    private lateinit var status: TextView
    private lateinit var address: TextView
    private lateinit var wireless: Switch
    private lateinit var copy: Button
    private lateinit var help: TextView
    private lateinit var tcpButton: Button
    private lateinit var wirelessOnBoot: Switch
    private lateinit var tcpOnBoot: Switch

    private lateinit var accessStatus: TextView
    private lateinit var accessButton: Button
    private lateinit var accessHelp: TextView

    private lateinit var proximity: Switch
    private lateinit var reapplyTweaks: Switch
    private val tweakRows = mutableListOf<Pair<Tweaks.Tweak, List<Pair<Tweaks.Option, Button>>>>()
    private lateinit var profileList: LinearLayout
    private val profileButtons = mutableListOf<View>()
    private lateinit var recordButton: Button
    private lateinit var statusText: TextView

    private lateinit var updateStatus: TextView
    private lateinit var updateButton: Button

    /** Controls that run shell commands, enabled only while headset access works. */
    private val shellControls = mutableListOf<View>()

    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newCachedThreadPool()
    private val nsd by lazy { getSystemService(NsdManager::class.java) }
    private val prefs by lazy { getSharedPreferences("state", MODE_PRIVATE) }
    private var discovery: NsdManager.DiscoveryListener? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var discoveredPort: Int? = null
        set(value) { field = value; HeadsetShell.hintPort = value }
    private var copyText: String? = null
    private var tcpPortOpen = false
    private var accessBusy = false
    private var proximityBusy = false
    private var props: Map<String, String> = emptyMap()
    private var propsLoaded = false
    private var recording = false
    private var release: Updater.Release? = null
    private var updateBusy = false
    private var updateMessage: String? = null

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = refresh()
    }
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            work.execute {
                val open = HeadsetShell.tcpPortOpen()
                main.post { if (open != tcpPortOpen) { tcpPortOpen = open; refresh() } }
            }
            main.postDelayed(this, 2_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pad = (32 * resources.displayMetrics.density).toInt()
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        heading("Wireless debugging")
        status = body(22f)
        wireless = switch("Wireless debugging") { setWirelessAdb(it) }
        address = body(40f).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, pad / 2, 0, pad / 2)
        }
        copy = button("Copy address") {
            copyText?.let {
                getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", it))
                toast("Copied $it")
            }
        }
        help = body()
        tcpButton = button("Also listen on port 5555", shell = true) {
            shellTask("Restarting adb on port 5555…") { HeadsetShell.listenOnTcpPort(this).ifBlank { "Listening on 5555" } }
        }
        body().text = "Port 5555 never changes, so a computer can always connect to the same address. " +
            "Restarting adb drops any computer connected now."
        wirelessOnBoot = switch("Turn wireless debugging on after a restart") { Boot.setWireless(this, it) }
        tcpOnBoot = switch("Listen on port 5555 after a restart") { Boot.setTcpPort(this, it) }

        heading("Headset access")
        accessStatus = body(22f)
        accessButton = button("", action = ::onAccessButton)
        accessHelp = body()

        heading("Proximity sensor")
        proximity = switch("Keep the display on when the headset is off my head", shell = true) { setProximityOff(it) }
        body().text = "Stops the headset sleeping while it sits on the desk. " +
            "The sensor comes back when you turn this off or the headset restarts."

        heading("Boundary")
        Tweaks.boundary.forEach(::tweakRow)
        body().text = "Pausing the boundary hides it and stops it pausing apps when you walk out of it. Mind the furniture."

        heading("Performance")
        Tweaks.performance.forEach(::tweakRow)
        body().text = "Apps started after a change use it. Higher CPU and GPU levels run hotter and drain the battery faster; " +
            "a higher eye resolution is sharper but costs frame rate."
        reapplyTweaks = switch("Set these again after a restart") { Tweaks.setReapplyOnBoot(this, it) }

        heading("App profiles")
        profileList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }.also(column::addView)
        button("New profile", shell = true, action = ::pickProfileApp)
        body().text = "Performance settings for one app. Start the app with its Launch button here, not from the Library: " +
            "it sets the profile, then restarts the app so the app uses it. The settings stay set afterwards."
        showProfiles()

        heading("Casting and recording")
        Tweaks.capture.forEach(::tweakRow)
        button("Screenshot in 5 seconds", shell = true) {
            toast("Screenshot in 5 seconds")
            shellTask(null) { Thread.sleep(5_000); Tools.screenshot(this) }
        }
        recordButton = button("", shell = true) {
            val start = !recording
            shellTask(null) { Tools.recording(this, start).also { main.post { recording = start; refresh() } } }
        }

        heading("Apps")
        button("Install an APK from Downloads", shell = true, action = ::pickApk)
        button("Grant a permission to an app", shell = true, action = ::pickGrantApp)

        heading("Logs")
        button("Show recent log", shell = true) { showLog(errorsOnly = false) }
        button("Show recent errors", shell = true) { showLog(errorsOnly = true) }
        button("Save the log to Downloads", shell = true) { shellTask("Saving the log…") { "Saved ${Tools.saveLogcat(this)}" } }
        button("Save a bug report to Downloads", shell = true) {
            shellTask("Making a bug report. This takes a few minutes…") { "Saved ${Tools.bugReport(this)}" }
        }

        heading("Hidden settings")
        button("Open a hidden settings page", shell = true, action = ::pickSettingsPage)
        body().text = "Android's own settings pages, which the Quest menus hide. Some are blocked and won't open."

        heading("Headset status")
        statusText = body().apply { typeface = Typeface.MONOSPACE }
        button("Refresh", action = ::loadStatus)

        heading("Updates")
        updateStatus = body(22f)
        updateButton = button("", action = ::onUpdateButton)

        setContentView(ScrollView(this).apply { addView(column) })
        checkForUpdate()
        loadStatus()
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 28f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(0, pad, 0, pad / 4)
    }.also(column::addView)

    private fun body(size: Float = 18f) = TextView(this).apply { textSize = size; setTextIsSelectable(true) }.also(column::addView)

    private fun button(text: String, shell: Boolean = false, action: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = 20f
        setOnClickListener { action() }
        if (shell) shellControls += this
    }.also(column::addView)

    private fun switch(text: String, shell: Boolean = false, onChange: (Boolean) -> Unit) = Switch(this).apply {
        this.text = text
        textSize = 22f
        setPadding(0, pad / 4, 0, pad / 4)
        setOnClickListener { onChange(isChecked) }
        if (shell) shellControls += this
    }.also(column::addView)

    private fun tweakRow(tweak: Tweaks.Tweak) {
        TextView(this).apply { text = tweak.title; textSize = 20f; setPadding(0, pad / 3, 0, 0) }.also(column::addView)
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val buttons = tweak.options.map { option ->
            option to Button(this).apply {
                textSize = 18f
                isAllCaps = false
                setOnClickListener {
                    shellTask(null) {
                        Tweaks.apply(this@MainActivity, tweak, option)
                        loadProps()
                        "${tweak.title}: ${option.label}"
                    }
                }
                row.addView(this)
                shellControls += this
            }
        }
        column.addView(HorizontalScrollView(this).apply { addView(row) })
        tweakRows += tweak to buttons
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action != Updater.ACTION_INSTALL_STATUS) return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let(::startActivity)
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> showUpdate("Install failed: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(Settings.Global.getUriFor(ADB_WIFI), false, observer)
        startDiscovery()
        main.post(tick)
        if (HeadsetShell.isTrusted(this)) work.execute {
            runCatching { loadProps() }
            runCatching { Tools.isRecording(this) }.onSuccess { main.post { recording = it; refresh() } }
        }
    }

    override fun onStop() {
        main.removeCallbacks(tick)
        contentResolver.unregisterContentObserver(observer)
        stopDiscovery()
        super.onStop()
    }

    override fun onDestroy() {
        work.shutdown()
        super.onDestroy()
    }

    private fun granted() =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    private fun wirelessAdbOn() = Settings.Global.getInt(contentResolver, ADB_WIFI, 0) == 1

    private fun shellReady() = HeadsetShell.isTrusted(this) && (wirelessAdbOn() || tcpPortOpen)

    private fun setWirelessAdb(on: Boolean) {
        if (!granted()) return refresh()
        runCatching { Settings.Global.putInt(contentResolver, ADB_WIFI, if (on) 1 else 0) }
            .onFailure { toast("Could not change the setting: ${it.message}") }
        if (!on) discoveredPort = null
        refresh()
    }

    private fun onAccessButton() {
        if (HeadsetShell.isTrusted(this)) {
            HeadsetShell.forget(this)
            return refresh()
        }
        accessBusy = true
        refresh()
        background({ HeadsetShell.trust(this) }) { result ->
            accessBusy = false
            result.onSuccess {
                toast("Headset access is set up")
                work.execute { runCatching { loadProps() } }
            }.onFailure { toast("Not set up: ${it.message}") }
        }
    }

    private fun loadProps() {
        val loaded = Tweaks.read(this)
        main.post {
            props = loaded
            propsLoaded = true
            refresh()
        }
    }

    private fun bootCount() = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** prox_close lasts until it is undone or the headset restarts. */
    private fun proximityOff() = prefs.getInt(PROXIMITY_OFF_BOOT, -1) == bootCount()

    private fun setProximityOff(off: Boolean) {
        proximityBusy = true
        refresh()
        val action = if (off) "com.oculus.vrpowermanager.prox_close" else "com.oculus.vrpowermanager.automation_disable"
        background({ HeadsetShell.exec(this, "am broadcast -a $action") }) { result ->
            proximityBusy = false
            result.onSuccess { prefs.edit().putInt(PROXIMITY_OFF_BOOT, if (off) bootCount() else -1).apply() }
                .onFailure { toast(it.message ?: "Failed") }
        }
    }

    private fun showProfiles() {
        profileList.removeAllViews()
        profileButtons.clear()
        for (pkg in Profiles.packages(this)) {
            TextView(this).apply {
                text = "$pkg\n${Profiles.summary(Profiles.get(this@MainActivity, pkg))}"
                textSize = 18f
                setPadding(0, pad / 3, 0, 0)
            }.also(profileList::addView)
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf(
                "Launch" to { shellTask("Starting $pkg…") { Profiles.launch(this, pkg).also { loadProps() } } },
                "Edit" to { editProfile(pkg, Profiles.get(this, pkg).toMutableMap()) },
            ).forEach { (label, action) ->
                Button(this).apply {
                    text = label
                    textSize = 18f
                    isAllCaps = false
                    setOnClickListener { action() }
                    row.addView(this)
                    profileButtons += this
                }
            }
            profileList.addView(row)
        }
        refresh()
    }

    private fun pickProfileApp() = shellTask(null) {
        val apps = Tools.userApps(this) - Profiles.packages(this).toSet()
        main.post {
            if (apps.isEmpty()) return@post toast("Every app has a profile")
            choose("Profile for which app?", apps) { editProfile(apps[it], mutableMapOf()) }
        }
        null
    }

    private fun editProfile(pkg: String, draft: MutableMap<String, String>) {
        val tweaks = Profiles.tweaks
        val items = tweaks.map { tweak -> "${tweak.title}: ${tweak.selected(draft)?.label ?: "Custom"}" }
        AlertDialog.Builder(this).setTitle(pkg)
            .setItems(items.toTypedArray()) { _, index ->
                val tweak = tweaks[index]
                choose(tweak.title, tweak.options.map { it.label }) { option ->
                    tweak.props.zip(tweak.options[option].values).forEach { (prop, value) -> draft[prop] = value }
                    editProfile(pkg, draft)
                }
            }
            .setPositiveButton("Save") { _, _ -> Profiles.save(this, pkg, draft); showProfiles() }
            .setNeutralButton("Delete") { _, _ -> Profiles.delete(this, pkg); showProfiles() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickApk() = shellTask(null) {
        val apks = Tools.downloadedApks(this)
        main.post {
            if (apks.isEmpty()) return@post toast("No APKs in Downloads")
            choose("Install which APK?", apks.map { it.removePrefix("/sdcard/Download/") }) { index ->
                shellTask("Installing…") { Tools.installApk(this, apks[index]).ifBlank { "Installed" } }
            }
        }
        null
    }

    private fun pickGrantApp() = shellTask(null) {
        val apps = Tools.userApps(this)
        main.post {
            choose("Which app?", apps) { app ->
                choose("Which permission for ${apps[app]}?", Tools.permissions.map { it.label }) { permission ->
                    AlertDialog.Builder(this)
                        .setTitle("${Tools.permissions[permission].label} for ${apps[app]}")
                        .setPositiveButton("Grant") { _, _ -> setPermission(apps[app], permission, true) }
                        .setNegativeButton("Revoke") { _, _ -> setPermission(apps[app], permission, false) }
                        .setNeutralButton("Cancel", null)
                        .show()
                }
            }
        }
        null
    }

    private fun setPermission(pkg: String, permission: Int, grant: Boolean) = shellTask(null) {
        Tools.setPermission(this, pkg, Tools.permissions[permission], grant)
        "${if (grant) "Granted" else "Revoked"} ${Tools.permissions[permission].label} for $pkg"
    }

    private fun pickSettingsPage() = choose("Open which page?", Tools.hiddenSettings.map { it.label }) { index ->
        shellTask(null) { Tools.openSettingsPage(this, Tools.hiddenSettings[index]); null }
    }

    private fun showLog(errorsOnly: Boolean) = shellTask(null) {
        val log = Tools.logcat(this, errorsOnly)
        main.post {
            val text = TextView(this).apply {
                this.text = log.ifBlank { "Empty" }
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextIsSelectable(true)
                setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            }
            val scroll = ScrollView(this).apply { addView(text) }
            AlertDialog.Builder(this).setTitle(if (errorsOnly) "Recent errors" else "Recent log")
                .setView(scroll).setPositiveButton("Close", null).show()
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
        null
    }

    private fun loadStatus() {
        val shell = shellReady()
        background({ Tools.status(this, shell) }) { result ->
            statusText.text = result.getOrElse { it.message ?: "Could not read" } +
                if (shell) "" else "\n\nSet up headset access for temperatures and controllers."
        }
    }

    private fun choose(title: String, items: List<String>, picked: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setItems(items.toTypedArray()) { _, index -> picked(index) }
            .setNegativeButton("Cancel", null).show()
    }

    /** Runs [task] off the main thread and toasts what it returns, or its error. */
    private fun shellTask(startMessage: String?, task: () -> String?) {
        startMessage?.let(::toast)
        background(task) { result ->
            result.onSuccess { it?.takeIf(String::isNotBlank)?.let(::toast) }.onFailure { toast(it.message ?: "Failed") }
        }
    }

    private fun checkForUpdate() {
        updateBusy = true
        release = null
        showUpdate("Checking for updates…")
        background({ Updater.newerRelease(this) }) { result ->
            updateBusy = false
            result.onSuccess {
                release = it
                showUpdate(if (it == null) "Up to date" else "Version ${it.version} is available")
            }.onFailure { showUpdate("Could not check: ${it.message}") }
        }
    }

    private fun onUpdateButton() {
        val target = release ?: return checkForUpdate()
        updateBusy = true
        showUpdate("Downloading ${target.version}…")
        val shell = shellReady()
        background({
            val apk = Updater.download(this, target)
            // Through adbd the update installs without a prompt; success ends this process.
            if (shell && runCatching { HeadsetShell.install(this, apk) }.isSuccess) return@background
            check(packageManager.canRequestPackageInstalls()) { "needs permission to install apps" }
            Updater.installWithPrompt(this, apk)
        }) { result ->
            updateBusy = false
            result.onSuccess { showUpdate("Installing ${target.version}…") }.onFailure { error ->
                showUpdate("Could not install: ${error.message}")
                if (!packageManager.canRequestPackageInstalls()) {
                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
                }
            }
        }
    }

    private fun showUpdate(message: String) {
        updateMessage = message
        refresh()
    }

    private fun <T> background(task: () -> T, done: (Result<T>) -> Unit) {
        work.execute {
            val result = runCatching(task)
            main.post {
                if (isDestroyed) return@post
                done(result)
                refresh()
            }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun ipv4(): String? {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val link = connectivity.getLinkProperties(connectivity.activeNetwork) ?: return null
        return link.linkAddresses.map { it.address }
            .firstOrNull { it is Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }

    private fun refresh() {
        if (!::updateButton.isInitialized) return
        val on = wirelessAdbOn()
        val ip = ipv4()
        if (!on) discoveredPort = null
        val port = discoveredPort
        wireless.isEnabled = granted()
        wireless.isChecked = on
        status.text = when {
            !granted() -> "Needs a one-time permission"
            ip == null -> "Not connected to Wi-Fi"
            on && tcpPortOpen -> "On, and listening on port 5555"
            on -> "On"
            tcpPortOpen -> "Off, but listening on port 5555"
            else -> "Off"
        }
        copyText = when {
            ip == null -> null
            tcpPortOpen -> "$ip:5555"
            on && port != null -> "$ip:$port"
            else -> null
        }
        address.text = copyText ?: if (on && ip != null) "$ip:… finding port" else "—"
        copy.isEnabled = copyText != null
        help.text = when {
            !granted() -> "Plug the headset into a computer once and run:\n\n" +
                "adb shell pm grant dev.questadb android.permission.WRITE_SECURE_SETTINGS\n\n" +
                "The permission survives reboots."
            on || tcpPortOpen -> "On the computer run\n  adb connect ${copyText ?: "<address>"}\n\n" +
                "Quest has no pairing screen, so a computer must have been allowed once over USB " +
                "(\"Always allow from this computer\")." +
                if (tcpPortOpen) "" else " The port changes each time wireless debugging is turned on."
            else -> "The first time on a network, the headset asks to allow wireless debugging there.\n" +
                "It turns itself off when the headset restarts or changes network."
        }
        wirelessOnBoot.isEnabled = granted()
        wirelessOnBoot.isChecked = Boot.wireless(this)
        tcpOnBoot.isEnabled = HeadsetShell.isTrusted(this)
        tcpOnBoot.isChecked = Boot.tcpPort(this)

        val trusted = HeadsetShell.isTrusted(this)
        val ready = shellReady()
        accessStatus.text = when {
            accessBusy -> "Waiting for you to allow it in the headset…"
            ready -> "Ready"
            trusted -> "Set up. Turn wireless debugging on to use it."
            else -> "Not set up"
        }
        accessButton.text = if (trusted) "Forget headset access" else "Set up headset access"
        accessButton.isEnabled = !accessBusy && (trusted || tcpPortOpen)
        accessHelp.text = when {
            trusted -> "This app runs adb commands on the headset itself while wireless debugging is on. " +
                "Everything below needs it."
            tcpPortOpen -> "Tap Set up, then choose Allow on the headset's \"Allow USB debugging?\" prompt " +
                "(tick \"Always allow\")."
            else -> "Once, with the headset plugged into a computer, run:\n\n  adb tcpip 5555\n\n" +
                "Then tap Set up here. After that no cable is needed, even after a restart."
        }

        shellControls.forEach { it.isEnabled = ready }
        profileButtons.forEach { it.isEnabled = ready }
        tcpButton.isEnabled = ready && !tcpPortOpen
        proximity.isEnabled = ready && !proximityBusy
        proximity.isChecked = proximityOff()
        reapplyTweaks.isEnabled = trusted
        reapplyTweaks.isChecked = Tweaks.reapplyOnBoot(this)
        for ((tweak, buttons) in tweakRows) {
            val selected = if (propsLoaded) tweak.selected(props) else null
            buttons.forEach { (option, button) -> button.text = if (option === selected) "✓ ${option.label}" else option.label }
        }
        recordButton.text = if (recording) "Stop recording" else "Start recording"

        updateStatus.text = "Version ${Updater.installedVersion(this)}" + (updateMessage?.let { "\n$it" } ?: "")
        updateButton.isEnabled = !updateBusy
        updateButton.text = release?.let { "Update to ${it.version}" } ?: "Check for updates"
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
        const val PROXIMITY_OFF_BOOT = "proximity_off_boot"
    }
}
