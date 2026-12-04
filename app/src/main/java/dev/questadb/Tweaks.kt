package dev.questadb

import android.content.Context

/** Quest system properties a shell can set. They apply to apps started afterwards and reset on restart. */
object Tweaks {
    class Option(val label: String, val values: List<String>)
    class Tweak(val title: String, val props: List<String>, val options: List<Option>) {
        fun selected(current: Map<String, String>): Option? =
            options.firstOrNull { option -> props.zip(option.values).all { (prop, value) -> current[prop].orEmpty() == value } }
    }

    private fun tweak(title: String, prop: String, vararg options: Pair<String, String>) =
        Tweak(title, listOf(prop), listOf(Option("Default", listOf(""))) + options.map { Option(it.first, listOf(it.second)) })

    private fun sizes(title: String, width: String, height: String, vararg sizes: Pair<Int, Int>) =
        Tweak(title, listOf(width, height), listOf(Option("Default", listOf("", ""))) +
            sizes.map { (w, h) -> Option("$w×$h", listOf("$w", "$h")) })

    val boundary = listOf(
        Tweak("Boundary", listOf("debug.oculus.guardian_pause"), listOf(Option("Normal", listOf("")), Option("Paused", listOf("1")))),
    )

    val performance = listOf(
        tweak("Refresh rate", "debug.oculus.refreshRate", "72" to "72", "90" to "90", "120" to "120"),
        tweak("CPU level", "debug.oculus.cpuLevel", *(1..5).map { "$it" to "$it" }.toTypedArray()),
        tweak("GPU level", "debug.oculus.gpuLevel", *(1..5).map { "$it" to "$it" }.toTypedArray()),
        sizes("Eye resolution", "debug.oculus.textureWidth", "debug.oculus.textureHeight",
            1440 to 1584, 2064 to 2208, 2560 to 2736, 3072 to 3264),
        tweak("Foveation", "debug.oculus.foveation.level", "Off" to "0", "Low" to "1", "Medium" to "2", "High" to "3", "Highest" to "4"),
        tweak("Dynamic foveation", "debug.oculus.foveation.dynamic", "Off" to "0", "On" to "1"),
    )

    val capture = listOf(
        sizes("Size", "debug.oculus.capture.width", "debug.oculus.capture.height", 1280 to 720, 1920 to 1080, 2560 to 1440),
        tweak("Bitrate", "debug.oculus.capture.bitrate", "10 Mb/s" to "10000000", "20 Mb/s" to "20000000",
            "40 Mb/s" to "40000000", "60 Mb/s" to "60000000"),
        tweak("Frame rate", "debug.oculus.capture.fps", "30" to "30", "60" to "60"),
        tweak("Full-rate capture", "debug.oculus.fullRateCapture", "Off" to "0", "On" to "1"),
    )

    private val all get() = boundary + performance + capture

    fun read(context: Context): Map<String, String> {
        val output = HeadsetShell.exec(context, "getprop | grep '^\\[debug\\.oculus\\.'")
        return Regex("""^\[([^\]]+)]: \[(.*)]$""", RegexOption.MULTILINE).findAll(output)
            .associate { it.groupValues[1] to it.groupValues[2] }
    }

    fun apply(context: Context, tweak: Tweak, option: Option) {
        HeadsetShell.exec(context, setCommand(tweak.props.zip(option.values)))
        val edit = prefs(context).edit()
        tweak.props.zip(option.values).forEach { (prop, value) -> if (value.isEmpty()) edit.remove(prop) else edit.putString(prop, value) }
        edit.apply()
    }

    fun reapplyOnBoot(context: Context) = prefs(context).getBoolean(REAPPLY, false)

    fun setReapplyOnBoot(context: Context, on: Boolean) = prefs(context).edit().putBoolean(REAPPLY, on).apply()

    fun reapply(context: Context) {
        val known = all.flatMap { it.props }.toSet()
        val saved = prefs(context).all.filterKeys { it in known }.mapValues { it.value.toString() }.toList()
        if (saved.isNotEmpty()) HeadsetShell.exec(context, setCommand(saved))
    }

    private fun setCommand(values: List<Pair<String, String>>) =
        values.joinToString("; ") { (prop, value) -> "setprop $prop ${HeadsetShell.quote(value)}" }

    private fun prefs(context: Context) = context.getSharedPreferences("tweaks", Context.MODE_PRIVATE)

    private const val REAPPLY = "reapply_on_boot"
}
