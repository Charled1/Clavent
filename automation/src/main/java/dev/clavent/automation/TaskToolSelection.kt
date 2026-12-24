package dev.clavent.automation

/** Allowed-tool field for dsh tasks: common engine/phone tools plus arbitrary task_* names. */
object TaskToolSelection {
    val SUGGESTED =
        listOf(
            "bash",
            "read",
            "write",
            "edit",
            "grep",
            "glob",
            "notif_read",
            "notif_reply",
            "screen_read",
            "screen_do",
            "screen_tap",
            "screen_type",
            "android_shell",
            "task_create",
            "task_list",
        )
    private val TOOL = Regex("[A-Za-z0-9_.:-]+")

    fun parse(value: String): List<String> =
        value.split(',', '\n', ';')
            .map(String::trim)
            .filter { TOOL.matches(it) }
            .distinct()

    fun format(tools: List<String>): String = tools.joinToString(", ")
}
