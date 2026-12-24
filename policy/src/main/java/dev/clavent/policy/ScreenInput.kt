package dev.clavent.policy

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Orion t10: the screen tools are not the only way to act on the screen. `android_shell` can inject input through
 * Shizuku, so the financial-app rule looks at its command too.
 */
object ScreenInput {
    /** Input injection anywhere in the command (a `;`/`&&` chain counts). */
    private val DRIVES = Regex("""(^|[\s;&|(])(input|monkey|sendevent|uiautomator)(\s|$)""")

    /** True for an `android_shell` call that injects input; screen tools are judged by their group and risk. */
    fun drives(
        tool: String,
        args: JsonObject,
    ): Boolean = tool == "android_shell" && DRIVES.containsMatchIn((args["command"] as? JsonPrimitive)?.content.orEmpty())
}
