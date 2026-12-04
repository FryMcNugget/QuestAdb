package dev.questadb

import android.content.Context
import org.json.JSONObject

/** Performance settings saved for one app, set just before that app starts. */
object Profiles {
    val tweaks get() = Tweaks.performance

    private val props get() = tweaks.flatMap { it.props }

    fun packages(context: Context): List<String> = prefs(context).all.keys.sorted()

    /** The app's saved values; a missing prop means Default. */
    fun get(context: Context, pkg: String): Map<String, String> {
        val json = prefs(context).getString(pkg, null)?.let(::JSONObject) ?: return emptyMap()
        return json.keys().asSequence().associateWith { json.getString(it) }
    }

    fun save(context: Context, pkg: String, values: Map<String, String>) {
        val json = JSONObject()
        values.filter { it.key in props && it.value.isNotEmpty() }.forEach { (prop, value) -> json.put(prop, value) }
        prefs(context).edit().putString(pkg, json.toString()).apply()
    }

    fun delete(context: Context, pkg: String) = prefs(context).edit().remove(pkg).apply()

    fun summary(values: Map<String, String>): String =
        tweaks.mapNotNull { tweak -> tweak.selected(values)?.takeIf { it !== tweak.options.first() }?.let { "${tweak.title} ${it.label}" } }
            .joinToString(", ").ifEmpty { "All default" }

    /** The settings stay set afterwards, for whatever starts next, until they are changed again. */
    fun launch(context: Context, pkg: String): String {
        val values = get(context, pkg)
        val set = props.joinToString("; ") { "setprop $it ${HeadsetShell.quote(values[it].orEmpty())}" }
        val app = HeadsetShell.quote(pkg)
        val output = HeadsetShell.run(context, "$set; am force-stop $app; monkey -p $app -c android.intent.category.LAUNCHER 1").output
        check(!output.contains("No activities found")) { "$pkg has no launcher activity" }
        return "Started $pkg"
    }

    private fun prefs(context: Context) = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)
}
