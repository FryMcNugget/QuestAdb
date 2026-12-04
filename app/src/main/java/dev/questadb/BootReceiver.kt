package dev.questadb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext
        val wireless = Boot.wireless(app)
        val tcp = Boot.tcpPort(app) && HeadsetShell.isTrusted(app)
        val tweaks = Tweaks.reapplyOnBoot(app) && HeadsetShell.isTrusted(app)
        if (!wireless && !tcp && !tweaks) return
        runCatching { Settings.Global.putInt(app.contentResolver, "adb_wifi_enabled", 1) }
        if (!tcp && !tweaks) return
        val pending = goAsync()
        Thread {
            try {
                // Wireless debugging needs Wi-Fi first, and a receiver gets about a minute.
                val deadline = SystemClock.elapsedRealtime() + 50_000
                var done = false
                while (!done && SystemClock.elapsedRealtime() < deadline) {
                    done = runCatching {
                        if (tweaks) Tweaks.reapply(app)
                        if (tcp && !HeadsetShell.tcpPortOpen()) HeadsetShell.listenOnTcpPort(app)
                    }.isSuccess
                    if (!done) Thread.sleep(3_000)
                }
            } finally {
                pending.finish()
            }
        }.start()
    }
}

object Boot {
    private fun prefs(context: Context) = context.getSharedPreferences("boot", Context.MODE_PRIVATE)
    fun wireless(context: Context) = prefs(context).getBoolean("wireless", false)
    fun setWireless(context: Context, on: Boolean) = prefs(context).edit().putBoolean("wireless", on).apply()
    fun tcpPort(context: Context) = prefs(context).getBoolean("tcp_port", false)
    fun setTcpPort(context: Context, on: Boolean) = prefs(context).edit().putBoolean("tcp_port", on).apply()
}
