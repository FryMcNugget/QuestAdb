package dev.questadb

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shell actions behind the toolbox section. Each blocks; call off the main thread. */
object Tools {
    const val OUTPUT_DIR = "/sdcard/Download/QuestDevTools"
    private const val SCREENSHOT_DIR = "/sdcard/Oculus/Screenshots"
    private const val METACAM = "com.oculus.metacam/.capture.CaptureService"

    class Permission(val label: String, val grant: (String) -> String, val revoke: (String) -> String)

    private fun runtime(name: String) = Permission(name.substringAfterLast('.'),
        { "pm grant $it $name" }, { "pm revoke $it $name" })

    private fun appOp(label: String, op: String) = Permission(label,
        { "appops set $it $op allow" }, { "appops set $it $op default" })

    val permissions = listOf(
        runtime("android.permission.WRITE_SECURE_SETTINGS"),
        runtime("android.permission.READ_LOGS"),
        runtime("android.permission.DUMP"),
        runtime("android.permission.PACKAGE_USAGE_STATS"),
        appOp("Usage access", "GET_USAGE_STATS"),
        appOp("Draw over other apps", "SYSTEM_ALERT_WINDOW"),
        appOp("Install other apps", "REQUEST_INSTALL_PACKAGES"),
        appOp("All files access", "MANAGE_EXTERNAL_STORAGE"),
    )

    class Page(val label: String, val action: String)

    val hiddenSettings = listOf(
        Page("Android settings", "android.settings.SETTINGS"),
        Page("Developer options", "android.settings.APPLICATION_DEVELOPMENT_SETTINGS"),
        Page("All apps", "android.settings.MANAGE_ALL_APPLICATIONS_SETTINGS"),
        Page("Default apps", "android.settings.MANAGE_DEFAULT_APPS_SETTINGS"),
        Page("Wi-Fi", "android.settings.WIFI_SETTINGS"),
        Page("Bluetooth", "android.settings.BLUETOOTH_SETTINGS"),
        Page("Accessibility", "android.settings.ACCESSIBILITY_SETTINGS"),
        Page("Language", "android.settings.LOCALE_SETTINGS"),
        Page("Keyboard", "android.settings.INPUT_METHOD_SETTINGS"),
        Page("Date and time", "android.settings.DATE_SETTINGS"),
        Page("Storage", "android.settings.INTERNAL_STORAGE_SETTINGS"),
        Page("Battery usage", "android.intent.action.POWER_USAGE_SUMMARY"),
        Page("About", "android.settings.DEVICE_INFO_SETTINGS"),
    )

    fun userApps(context: Context): List<String> =
        HeadsetShell.exec(context, "pm list packages -3").lines().map { it.removePrefix("package:").trim() }
            .filter(String::isNotEmpty).sorted()

    fun setPermission(context: Context, pkg: String, permission: Permission, grant: Boolean): String =
        HeadsetShell.exec(context, if (grant) permission.grant(pkg) else permission.revoke(pkg))

    /** APKs in Download and its subfolders, newest first. */
    fun downloadedApks(context: Context): List<String> =
        HeadsetShell.exec(context, "find /sdcard/Download -maxdepth 3 -iname '*.apk' -type f -exec ls -t {} + 2>/dev/null")
            .lines().map(String::trim).filter(String::isNotEmpty)

    fun installApk(context: Context, path: String): String =
        HeadsetShell.exec(context, "pm install -r ${HeadsetShell.quote(path)}", timeoutMs = 300_000)

    fun logcat(context: Context, errorsOnly: Boolean): String =
        HeadsetShell.run(context, "logcat -d -t 600 -v time" + if (errorsOnly) " '*:E'" else "").output

    fun saveLogcat(context: Context): String {
        val file = "$OUTPUT_DIR/logcat-${stamp()}.txt"
        HeadsetShell.exec(context, "mkdir -p $OUTPUT_DIR && logcat -d -v threadtime > $file")
        return file
    }

    /** Takes a few minutes. bugreportz answers "OK:<path>" in shell's own storage. */
    fun bugReport(context: Context): String {
        val output = HeadsetShell.exec(context, "bugreportz", timeoutMs = 900_000)
        val path = output.lines().firstOrNull { it.startsWith("OK:") }?.removePrefix("OK:")?.trim()
            ?: error(output.ifBlank { "No bug report was made" })
        val file = "$OUTPUT_DIR/${path.substringAfterLast('/')}"
        HeadsetShell.exec(context, "mkdir -p $OUTPUT_DIR && cp ${HeadsetShell.quote(path)} $file")
        return file
    }

    /** Asks Quest's own capture service, which sees the composited view; screencap is the fallback. */
    fun screenshot(context: Context): String {
        val meta = HeadsetShell.run(context, "am startservice -n $METACAM -a TAKE_SCREENSHOT")
        if (meta.exitCode == 0 && !meta.output.contains("Error")) return "Saved to $SCREENSHOT_DIR"
        val file = "$SCREENSHOT_DIR/QuestDevTools-${stamp()}.png"
        HeadsetShell.exec(context, "mkdir -p $SCREENSHOT_DIR && screencap -p $file")
        return "Saved $file"
    }

    fun recording(context: Context, start: Boolean): String {
        val result = HeadsetShell.run(context, "am startservice -n $METACAM -a ${if (start) "START_CAPTURE" else "STOP_CAPTURE"}")
        check(result.exitCode == 0 && !result.output.contains("Error")) { result.output.ifBlank { "The capture service did not answer" } }
        return if (start) "Recording" else "Saved to /sdcard/Oculus/VideoShots"
    }

    fun openSettingsPage(context: Context, page: Page): String {
        val result = HeadsetShell.run(context, "am start -a ${page.action}")
        check(result.exitCode == 0 && !result.output.contains("Error")) { result.output.ifBlank { "Quest blocks this page" } }
        return result.output
    }

    fun status(context: Context, shell: Boolean): String = buildString {
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { battery ->
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 /
                battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val charging = when (battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                0 -> "on battery"
                BatteryManager.BATTERY_PLUGGED_USB -> "charging over USB"
                else -> "charging"
            }
            val temperature = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0
            appendLine("Headset battery: $level%, $charging, $temperature °C")
        }
        if (!shell) return@buildString
        runCatching {
            val thermal = HeadsetShell.run(context, "dumpsys thermalservice").output
            val section = thermal.substringAfter("Current temperatures from HAL:", "").substringBefore("Current cooling devices")
            Regex("""mValue=([\d.]+), mType=-?\d+, mName=([^,}]+)""").findAll(section).forEach {
                appendLine("${it.groupValues[2].trim()}: ${"%.1f".format(it.groupValues[1].toDouble())} °C")
            }
        }
        runCatching {
            HeadsetShell.run(context, "dumpsys OVRRemoteService").output.lines()
                .filter { it.contains("battery", ignoreCase = true) }.take(4).forEach { appendLine("Controllers: ${it.trim()}") }
        }
        runCatching { appendLine("Up: ${HeadsetShell.exec(context, "uptime -p")}") }
    }.trim()

    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
}
