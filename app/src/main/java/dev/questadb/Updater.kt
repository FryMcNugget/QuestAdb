package dev.questadb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    private const val REPO = "FryMcNugget/QuestAdb"
    const val ACTION_INSTALL_STATUS = "dev.questadb.INSTALL_STATUS"

    class Release(val version: String, val apkUrl: String, val notes: String)

    fun installedVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    /** The latest GitHub release when it is newer than this install, else null. */
    fun newerRelease(context: Context): Release? {
        val json = JSONObject(get("https://api.github.com/repos/$REPO/releases/latest"))
        val version = json.getString("tag_name").removePrefix("v")
        if (compareVersions(version, installedVersion(context)) <= 0) return null
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length()).map(assets::getJSONObject).firstOrNull { it.getString("name").endsWith(".apk") }
            ?: error("Release $version has no APK")
        return Release(version, apk.getString("browser_download_url"), json.optString("body"))
    }

    fun download(context: Context, release: Release): File {
        val file = File(context.cacheDir, "update.apk")
        open(release.apkUrl).inputStream.use { input -> file.outputStream().use(input::copyTo) }
        return file
    }

    /** Asks the system to install [apk]; the result comes back to MainActivity as [ACTION_INSTALL_STATUS]. */
    fun installWithPrompt(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            .apply { setAppPackageName(context.packageName) }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("update.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val status = Intent(context, MainActivity::class.java).setAction(ACTION_INSTALL_STATUS)
            val pending = PendingIntent.getActivity(context, id, status, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(pending.intentSender)
        }
    }

    internal fun compareVersions(a: String, b: String): Int {
        val left = a.split('.').map { it.toIntOrNull() ?: 0 }
        val right = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(left.size, right.size)) {
            val diff = left.getOrElse(i) { 0 } - right.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    private fun get(url: String) = open(url, "application/vnd.github+json").inputStream.bufferedReader().use { it.readText() }

    private fun open(url: String, accept: String = "application/octet-stream"): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        setRequestProperty("Accept", accept)
        setRequestProperty("User-Agent", "QuestDevTools")
        check(responseCode == 200) { "GitHub answered $responseCode" }
    }
}
