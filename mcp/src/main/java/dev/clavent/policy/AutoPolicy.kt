package dev.clavent.policy

/**
 * What auto-approve may cover, and how long it may last (PLAN §14 K2/Y9).
 * Full approval (app-wide, no time limit, never capped) approves everything; hardline checks run before
 * ApprovalCenter, so it never reaches them.
 *
 * The allow-list is positive (F5/D, ADR-0065): a tool may run without asking in Autonomous mode only when it is
 * named in [AUTO_OK]; an unclassified new tool asks. [CARD_REQUIRED] names the tools that always card
 * (sending, the phone shell, explicit memory writes). Tapping and typing are auto since ADR-0123: a tap or an Enter
 * that sends, pays or deletes is [TaskCalls.Outward] and keeps its card, and banking apps stay blocked. The engine shell
 * (dsh_bash and co.) is auto. Tools added after the inversion that install persistent code or automation
 * (miniapp_install/rollback, connector_save) are card-required; the rest of the new tools are auto-ok.
 * The cap turns a stored "always" into one 30-minute window so an old value cannot stay on forever.
 * Pure Kotlin, unit tested.
 */
object AutoPolicy {
    /** Tools Autonomous mode may approve without a card. Every registered tool is in here or in [CARD_REQUIRED]. */
    val AUTO_OK =
        setOf(
            "agent_list", "agent_run", "key_ask", "app_force_stop", "app_info", "app_list", "app_open", "app_open_screen",
            "approval_status", "approve", "archive_create", "archive_extract", "area_card", "brightness_set",
            "browser_click", "browser_fill", "browser_open", "browser_read", "budget_add", "budget_outlook", "budget_plan", "budget_fund", "budget_inbox",
            "budget_balance", "budget_draft", "budget_edit", "budget_export", "budget_goal_create", "budget_goal_delete",
            "budget_goal_set", "budget_goals", "budget_limit", "budget_recurring", "budget_remove",
            "budget_saving", "budget_saving_move", "budget_status", "calendar_add", "calendar_delete",
            "calendar_events", "calendar_free", "calendar_update", "call_log_read", "card_show", "clipboard_read", "clipboard_write",
            "connector_delete", "connector_list", "contact_find", "contact_list", "country_note", "data_summary",
            "deposit_add", "deposit_close", "deposit_list", "device_info", "diff_apply", "diff_check",
            "diff_create", "dnd_set", "doc_create", "doctor", "document_text", "dsh_adb_shell", "dsh_bash",
            "document_create",
            "dsh_pwsh", "dsh_shell", "dsh_terminal_open", "dsh_terminal_send", "dsh_termux_run",
            "file_delete", "file_hashes", "file_list", "file_move", "file_read", "file_restore",
            "file_search", "file_stats", "file_write", "flashlight", "fund_prices", "futures_account",
            "futures_action_propose", "futures_history", "futures_lab", "futures_lessons", "futures_lessons_forget",
            "futures_daily_report",
            "futures_note", "futures_paper_cancel", "futures_paper_list", "futures_paper_open",
            "futures_position_detail", "futures_propose", "futures_rule_propose", "futures_stop_propose",
            "futures_strategy",
            "gallery_list", "gap_forget", "gap_list", "health_delete", "health_goal_propose", "health_lab_draft", "health_labs",
            "health_med_add", "health_med_delete", "health_med_end", "health_med_list", "health_med_log",
            "health_note_add", "health_note_delete", "health_note_end", "health_notes", "health_query",
            "health_found", "health_record", "health_stress", "health_trial", "health_water_ask", "health_week", "image_chart", "image_ocr", "image_transform", "log_read",
            "market_data", "market_price", "mcp_server_status", "media_control", "media_end_list",
            "media_end_remove", "media_end_save", "media_generate_image",
            "media_generate_video", "media_status", "media_video_status", "memory_list", "memory_search",
            "memory_search_semantic", "memory_timeline", "miniapp_delete", "miniapp_guide", "miniapp_inspect",
            "miniapp_kv_get", "miniapp_kv_set", "miniapp_list", "miniapp_logs", "miniapp_storage_clear", "miniapp_try",
            "notif_dismiss", "notif_read", "notif_search", "notif_wait", "notify_user", "otp_fill",
            "password_fill", "permission_status", "portfolio_add_trade", "portfolio_edit_trade",
            "portfolio_list", "portfolio_place_fund", "portfolio_record_price", "portfolio_remove_trade", "portfolio_set_target",
            "portfolio_status", "price_alert_create", "price_alert_delete", "price_alert_list",
            "proactive_look", "proactive_settings", "goal_list", "goal_propose", "goal_pause",
            "goal_step", "goal_ask", "goal_remind",
            "exam_list", "exam_set", "mail_accounts", "mail_attachment", "mail_read", "mail_search", "list_find", "list_save",
            "opp_list", "opp_set", "opp_look", "opp_propose", "opp_drop", "opp_against", "opp_record", "opp_draft",
            "quota_status", "radio_set", "saved_search", "screen_capture", "screen_do", "screen_drag", "screen_find_text",
            "screen_handoff", "screen_key", "screen_memory_search_semantic", "screen_ocr", "screen_pinch",
            "screen_read", "screen_scroll", "screen_swipe", "screen_tap", "screen_type", "screen_wait", "skill_list", "skill_propose", "sms_read",
            "contribute_check", "contribute_offer", "crew_add", "crew_settings", "crew_setting_change", "crew_control", "social_draft", "social_status", "sports_live", "sports_match", "sports_search", "sports_set", "sports_settings",
            "sports_standings", "sports_what_if", "sports_team", "sports_today", "sports_watch", "sports_source_list",
            "sports_source_set", "sports_source_remove", "task_cancel_run",
            "task_create", "task_delete", "task_history", "task_list", "task_pause", "task_run",
            "task_update", "tool_catalog", "undo", "usage_stats", "video_assemble", "volume_set",
            "own_tool_call", "own_tool_list", "own_tool_propose",
            "workspace_release", "workspace_rollback", "workspace_snapshot", "workspace_status",
            "api_call", "api_services", "provider_list", "provider_test", "archive_search",
            "site_api_call", "site_api_find", "site_api_preview", "site_api_list", "site_api_repair", "site_api_save",
        )

    /** Tools that always card in Autonomous mode; only full approval (or a task allow-list) answers them silently. */
    val CARD_REQUIRED =
        setOf(
            "android_shell",
            "connector_save",
            "miniapp_install",
            "miniapp_rollback",
            "notif_reply",
            "health_watch",
            "memory_save",
            "memory_link",
            "memory_delete",
            "dsh_memory_save",
            "dsh_memory_delete",
            "api_service_propose",
            "api_service_delete", "provider_assign_role",
            "site_api_delete",
        )

    const val MAX_AUTO_MS = 30 * 60_000L

    /**
     * [outward] marks one call as sending / acting towards other people (TaskCalls.Outward): auto mode
     * must show its card, but full approval still covers it.
     */
    fun approves(
        tool: String,
        autoActive: Boolean,
        fullActive: Boolean,
        outward: Boolean = false,
    ): Boolean = fullActive || (autoActive && !outward && tool in AUTO_OK)

    /** 0 stays off, "always" becomes now+30 min, anything longer is capped; an already-expired time is kept as is. */
    fun cap(
        untilMs: Long,
        now: Long,
    ): Long =
        when {
            untilMs == 0L -> 0L
            untilMs == Long.MAX_VALUE -> now + MAX_AUTO_MS
            else -> untilMs.coerceAtMost(now + MAX_AUTO_MS)
        }
}
