package dev.clavent.ui.chat

import dev.clavent.R

/** A step as the agent says it, while it does it and once it did; [arg] fills both sentences when they take one. */
internal data class Voice(
    val now: Int,
    val did: Int,
    val arg: String? = null,
)

/** Every tool call as a first-person sentence. A tool nobody named here still reads as a sentence, never as its name. */
internal object StepVoice {
    private val looks =
        setOf("status", "list", "read", "search", "find", "history", "today", "team", "match", "live", "standings", "events", "detail", "balance", "goals", "outlook", "plan", "inbox", "info", "stats", "free")

    fun of(
        tool: String,
        summary: String,
    ): Voice {
        val name = tool.substringAfterLast("__").lowercase()
        val arg = StepText.arg(summary)?.takeIf { it.any(Char::isLetter) }
        if (name.endsWith("shell") || name == "bash" || name.startsWith("bash_")) return command(summary)
        return screen(name, arg) ?: web(name, summary) ?: phone(name) ?: areas(name) ?: files(name) ?: Voice(R.string.say_other_now, R.string.say_other_did)
    }

    /** Only the kind of a command is told; what it says itself stays behind the details. */
    fun command(line: String): Voice = CommandVoice.of(if ("<untrusted" in line) "" else line.trim().removePrefix("command:"))

    private fun screen(
        name: String,
        arg: String?,
    ): Voice? =
        when (name) {
            "app_open" -> if (arg == null) Voice(R.string.say_open_now, R.string.say_open_did) else Voice(R.string.say_open_of_now, R.string.say_open_of_did, arg)
            "screen_tap" -> if (arg == null) Voice(R.string.say_tap_now, R.string.say_tap_did) else Voice(R.string.say_tap_of_now, R.string.say_tap_of_did, arg)
            "screen_type" -> if (arg == null) Voice(R.string.say_type_now, R.string.say_type_did) else Voice(R.string.say_type_of_now, R.string.say_type_of_did, arg)
            "screen_do" -> if (arg == null) Voice(R.string.say_series_now, R.string.say_series_did) else Voice(R.string.say_series_of_now, R.string.say_series_of_did, arg)
            "screen_scroll", "screen_swipe", "screen_drag", "screen_pinch", "screen_key" -> Voice(R.string.say_move_now, R.string.say_move_did)
            "screen_wait" -> Voice(R.string.say_wait_now, R.string.say_wait_did)
            else -> if (name.startsWith("screen_")) Voice(R.string.say_look_now, R.string.say_look_did) else null
        }

    private fun web(
        name: String,
        summary: String,
    ): Voice? =
        when {
            name == "web_search" || name == "websearch" -> Voice(R.string.say_search_now, R.string.say_search_did)
            name.startsWith("web_") || name.startsWith("browser_") ->
                StepText.page(summary)?.let { Voice(R.string.say_page_of_now, R.string.say_page_of_did, it) } ?: Voice(R.string.say_page_now, R.string.say_page_did)
            name.startsWith("api_") || name.startsWith("site_api") -> Voice(R.string.say_api_now, R.string.say_api_did)
            else -> null
        }

    @Suppress("CyclomaticComplexMethod")
    private fun phone(name: String): Voice? =
        when {
            name == "notif_reply" || name.startsWith("sms_send") || name.startsWith("message_") -> Voice(R.string.say_reply_now, R.string.say_reply_did)
            name == "notif_wait" -> Voice(R.string.say_message_wait_now, R.string.say_message_wait_did)
            name == "notif_dismiss" -> Voice(R.string.say_dismiss_now, R.string.say_dismiss_did)
            name.startsWith("notif_") -> Voice(R.string.say_notif_now, R.string.say_notif_did)
            name == "notify_user" -> Voice(R.string.say_notify_now, R.string.say_notify_did)
            name.startsWith("mail_") -> Voice(R.string.say_mail_now, R.string.say_mail_did)
            name == "sms_read" || name.startsWith("call_log") -> Voice(R.string.say_calls_now, R.string.say_calls_did)
            name.startsWith("contact_") -> Voice(R.string.say_contact_now, R.string.say_contact_did)
            name.startsWith("app_") -> Voice(R.string.say_apps_now, R.string.say_apps_did)
            name.startsWith("clipboard_") -> Voice(R.string.say_clip_now, R.string.say_clip_did)
            name in setOf("volume_set", "brightness_set", "dnd_set", "radio_set", "media_control") -> Voice(R.string.say_device_now, R.string.say_device_did)
            name in setOf("device_info", "usage_stats", "quota_status", "permission_status", "battery_status", "media_status") -> Voice(R.string.say_state_now, R.string.say_state_did)
            name.startsWith("todo") -> Voice(R.string.say_plan_now, R.string.say_plan_did)
            name == "task" || name == "agent" || name.startsWith("subagent") || name.startsWith("delegate") || name == "helper_run" -> Voice(R.string.say_helper_now, R.string.say_helper_did)
            else -> null
        }

    private fun areas(name: String): Voice? {
        val look = name.substringAfter('_', "").split('_').any { it in looks }

        fun either(
            read: Voice,
            write: Voice,
        ) = if (look) read else write
        return when (name.substringBefore('_')) {
            "calendar" -> either(Voice(R.string.say_calendar_now, R.string.say_calendar_did), Voice(R.string.say_calendar_write_now, R.string.say_calendar_write_did))
            "budget", "deposit" -> either(Voice(R.string.say_budget_now, R.string.say_budget_did), Voice(R.string.say_budget_write_now, R.string.say_budget_write_did))
            "portfolio" -> either(Voice(R.string.say_invest_now, R.string.say_invest_did), Voice(R.string.say_invest_write_now, R.string.say_invest_write_did))
            "market", "fund", "price" -> Voice(R.string.say_price_now, R.string.say_price_did)
            "futures" -> Voice(R.string.say_futures_now, R.string.say_futures_did)
            "goal" -> Voice(R.string.say_goal_now, R.string.say_goal_did)
            "health" -> either(Voice(R.string.say_health_now, R.string.say_health_did), Voice(R.string.say_health_write_now, R.string.say_health_write_did))
            "sports" -> Voice(R.string.say_sports_now, R.string.say_sports_did)
            "memory", "dsh", "archive", "saved", "skill" ->
                if (name.endsWith("_save")) Voice(R.string.say_remember_now, R.string.say_remember_did) else Voice(R.string.say_memory_now, R.string.say_memory_did)
            "list" -> either(Voice(R.string.say_list_now, R.string.say_list_did), Voice(R.string.say_list_write_now, R.string.say_list_write_did))
            "task", "connector" -> if (name == "task_done") Voice(R.string.say_done_now, R.string.say_done_did) else Voice(R.string.say_jobs_now, R.string.say_jobs_did)
            "social" -> either(Voice(R.string.say_social_now, R.string.say_social_did), Voice(R.string.say_social_write_now, R.string.say_social_write_did))
            "crew" -> Voice(R.string.say_crew_now, R.string.say_crew_did)
            "contribute" -> Voice(R.string.say_share_now, R.string.say_share_did)
            "area" -> Voice(R.string.say_area_now, R.string.say_area_did)
            "card" -> Voice(R.string.say_card_now, R.string.say_card_did)
            "country" -> Voice(R.string.say_country_now, R.string.say_country_did)
            "tool" -> Voice(R.string.say_tools_now, R.string.say_tools_did)
            "miniapp" -> Voice(R.string.say_miniapp_now, R.string.say_miniapp_did)
            "own" ->
                if (name.endsWith("_propose")) Voice(R.string.say_own_write_now, R.string.say_own_write_did) else Voice(R.string.say_own_now, R.string.say_own_did)
            else -> null
        }
    }

    private fun files(name: String): Voice? =
        when {
            name in setOf("image_ocr", "gallery_list") -> Voice(R.string.say_photo_now, R.string.say_photo_did)
            name.startsWith("image_") || name.startsWith("media_generate") || name.startsWith("video_") -> Voice(R.string.say_draw_now, R.string.say_draw_did)
            name in setOf("read", "read_file", "glob", "grep", "ls", "file_read", "file_list", "file_search", "file_stats", "document_text") -> Voice(R.string.say_files_now, R.string.say_files_did)
            name in setOf("write", "edit", "write_file", "edit_file", "file_write", "doc_create", "document_create") -> Voice(R.string.say_write_now, R.string.say_write_did)
            name.startsWith("file_") -> Voice(R.string.say_tidy_now, R.string.say_tidy_did)
            else -> null
        }
}
