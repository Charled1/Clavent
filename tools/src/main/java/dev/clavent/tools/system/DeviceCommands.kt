package dev.clavent.tools.system

/** Pure command builders and checks behind the device tools, so they are unit tested without a phone. */
object DeviceCommands {
    val RADIOS = listOf("wifi", "bluetooth", "mobile_data", "location")
    val DND_MODES = listOf("off", "priority", "alarms", "total_silence")

    fun radio(
        which: String,
        on: Boolean,
    ): String =
        when (which) {
            "wifi" -> "svc wifi ${if (on) "enable" else "disable"}"
            "bluetooth" -> "svc bluetooth ${if (on) "enable" else "disable"}"
            "mobile_data" -> "svc data ${if (on) "enable" else "disable"}"
            "location" -> "cmd location set-location-enabled $on"
            else -> throw IllegalArgumentException(which)
        }

    /** How each radio reads back, for verification: a `settings get` command and the value meaning "on". */
    fun radioReadBack(which: String): Pair<String, String>? =
        when (which) {
            "wifi" -> "settings get global wifi_on" to "1"
            "bluetooth" -> "settings get global bluetooth_on" to "1"
            "mobile_data" -> "settings get global mobile_data" to "1"
            "location" -> "settings get secure location_mode" to "3"
            else -> null
        }

    fun dnd(mode: String): String =
        "cmd notification set_dnd " +
            when (mode) {
                "off" -> "off"
                "priority" -> "priority"
                "alarms" -> "alarms"
                "total_silence" -> "none"
                else -> throw IllegalArgumentException(mode)
            }

    /** null = automatic brightness; otherwise manual at [percent] (0 still leaves the screen readable at 1). */
    fun brightness(percent: Int?): List<String> =
        if (percent == null) {
            listOf("settings put system screen_brightness_mode 1")
        } else {
            val value = Math.round(percent.coerceIn(0, 100) * 255 / 100.0).toInt().coerceAtLeast(1)
            listOf("settings put system screen_brightness_mode 0", "settings put system screen_brightness $value")
        }

    fun volumeIndex(
        percent: Int,
        max: Int,
    ): Int = Math.round(percent.coerceIn(0, 100) * max / 100.0).toInt()

    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private val NEVER_STOP =
        setOf("android", "com.android.systemui", "com.android.phone", "moe.shizuku.privileged.api", "com.miui.home", "com.android.settings")

    /** Why [pkg] may not be force-stopped, or null. This app, the system and Shizuku would cut the agent off. */
    fun forceStopRefusal(
        pkg: String,
        own: String,
    ): String? =
        when {
            !PACKAGE.matches(pkg) -> "not a package name"
            pkg == own -> "this is Clavent itself"
            pkg in NEVER_STOP -> "system component the phone and the agent need"
            else -> null
        }

    fun tail(
        text: String,
        lines: Int,
    ): String = text.trimEnd('\n').lines().takeLast(lines.coerceAtLeast(1)).joinToString("\n")

    /** Clavent's own version as device_info reports it: name plus version code, e.g. "1.1.0-81ae5745 (code 8)". */
    fun appVersion(
        versionName: String?,
        versionCode: Long,
    ): String {
        val name = versionName?.trim()?.takeIf { it.isNotEmpty() } ?: "?"
        return "$name (code $versionCode)"
    }
}
