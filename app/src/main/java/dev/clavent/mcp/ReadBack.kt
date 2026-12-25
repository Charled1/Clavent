package dev.clavent.mcp

import dev.clavent.policy.TaskCalls

/** A successful lookup permits a decision, it does not certify that the write worked. */
internal class ReadBack(tools: Collection<PhoneTool>) {
    private val readers = tools.filter { it.risk == Risk.READ }.associateBy { it.name }
    private val routes =
        tools.filter { it.risk != Risk.READ }.associate { write ->
            write.name to candidates(write).filter { it in readers }
        }

    private fun candidates(write: PhoneTool): List<String> =
        when {
            write.name.startsWith("calendar_") -> listOf("calendar_events")
            write.name in setOf("budget_plan", "budget_fund", "budget_inbox") -> listOf("budget_outlook", "budget_status")
            write.name.startsWith("budget_") -> listOf("budget_status")
            write.name == "document_create" -> listOf("file_stats", "file_list")
            write.name == "radio_set" -> listOf("device_info", "screen_read", "screen_capture")
            write.name == "android_shell" -> listOf("screen_read", "screen_capture")
            write.group == "screen" || write.name in setOf("app_open", "password_fill") ->
                listOf("screen_read", "screen_capture", "screen_find_text")
            else -> readers.values.filter { it.group == write.group }.map { it.name }
        }

    /** The reads that can show what [write] changed. */
    fun readersOf(write: String): List<String> = routes[write].orEmpty()

    fun covers(
        write: String,
        read: String,
    ): Boolean = read in readersOf(write)

    /** The result ends with the screen as it is now, so there is nothing left to look up. */
    fun showsItself(write: String): Boolean = write == "screen_do"

    fun hint(
        write: String,
        grant: TaskCalls.Grant?,
    ): String {
        val available = readersOf(write).filter { grant == null || grant.allows(it) }.take(MAX_HINTS)
        return if (available.isEmpty()) {
            "No matching read is available here. Report the uncertainty and do not repeat the action."
        } else {
            "Inspect the affected target with ${available.joinToString(" or ")}. " +
                "Compare it with the requested change. Only retry if the change is absent."
        }
    }

    private companion object {
        const val MAX_HINTS = 3
    }
}

internal fun ToolResult.isObservation(): Boolean =
    effect == Effect.NO_CHANGE && (text.isNotBlank() || image != null) &&
        (verification == null || verification == Verification.VERIFIED)
