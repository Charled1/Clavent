package dev.clavent.ui.settings

import androidx.annotation.StringRes
import dev.clavent.proactive.R as PR
import dev.clavent.R
import java.util.Locale

/** The subjects of the settings home in the order they are shown (maketler-13), then the two that stand elsewhere. */
enum class SettingsGroup(
    /** The name of its first page, so the row and the page it opens are called the same. */
    @StringRes val title: Int,
) {
    MODEL(R.string.page_model),
    ASK(R.string.page_ask),
    LOOK(R.string.page_look),
    TELL(R.string.page_tell),
    TALK(R.string.page_talk),
    LINKS(R.string.page_links),
    APP(R.string.page_app),
    ABOUT(R.string.set_about),

    /** An area keeps its settings with itself; the home only leads there. */
    AREAS(R.string.home_areas),

    /** What the helper did and learned; opened from the drawer as its notebook. */
    NOTES(R.string.page_notes),
}

/** One page; the first of each group is the one its row opens, the others stand behind that page. AUTOMATION, MINI_APPS, MEMORY and DIAGNOSTICS open existing screens. */
enum class SettingsPage(
    val group: SettingsGroup,
    @StringRes val title: Int,
    /** The grey second line under the top-bar title (Stitch 11/12/13); null keeps the plain title. */
    @StringRes val subtitle: Int? = null,
) {
    MODELS(SettingsGroup.MODEL, R.string.page_model),
    DECISION(SettingsGroup.MODEL, R.string.decision_title),
    API_KEYS(SettingsGroup.MODEL, R.string.api_keys_title, R.string.api_keys_subtitle),
    SECURITY(SettingsGroup.ASK, R.string.page_ask),
    APPROVALS(SettingsGroup.ASK, R.string.grants_active),
    AGENT_LIMITS(SettingsGroup.ASK, R.string.agent_limits_title, R.string.agent_limits_subtitle),
    APP_ACCESS(SettingsGroup.LOOK, R.string.page_look),
    TELL(SettingsGroup.TELL, R.string.page_tell),
    PROACTIVE(SettingsGroup.TELL, R.string.page_watch),
    NOTIFICATIONS(SettingsGroup.TELL, R.string.page_all_news),
    CONVERSATION(SettingsGroup.TALK, R.string.page_talk),
    LINKS(SettingsGroup.LINKS, R.string.page_links),
    PHONE_CONTROL(SettingsGroup.LINKS, R.string.page_all_links),
    MAIL(SettingsGroup.LINKS, R.string.mail_title),
    MCP_SKILLS(SettingsGroup.LINKS, R.string.page_pc, R.string.mcp_subtitle),
    DIAGNOSTICS(SettingsGroup.LINKS, R.string.page_records),
    APPEARANCE(SettingsGroup.APP, R.string.page_app),
    BACKUP(SettingsGroup.APP, R.string.backup_page_title, R.string.backup_subtitle),
    EXPORT(SettingsGroup.APP, R.string.export_title, R.string.export_subtitle),
    ABOUT(SettingsGroup.ABOUT, R.string.set_about),
    RELEASE_NOTES(SettingsGroup.ABOUT, R.string.release_notes_title),
    LICENSES(SettingsGroup.ABOUT, R.string.licences_title),
    PRIVACY(SettingsGroup.ABOUT, R.string.privacy_title),
    FEEDBACK(SettingsGroup.ABOUT, R.string.feedback_title),
    COFFEE(SettingsGroup.ABOUT, R.string.coffee_title),
    BUDGET(SettingsGroup.AREAS, R.string.nav_budget),
    FUTURES(SettingsGroup.AREAS, R.string.futures_settings),
    HEALTH(SettingsGroup.AREAS, R.string.settings_health),
    SPORTS(SettingsGroup.AREAS, R.string.settings_sports),
    GOALS(SettingsGroup.AREAS, R.string.goals_title),
    AUTOMATION(SettingsGroup.AREAS, R.string.settings_page_triggers),
    MINI_APPS(SettingsGroup.AREAS, R.string.apps_title),
    NOTEBOOK(SettingsGroup.NOTES, R.string.page_notes),
    WHAT_DID_I_DO(SettingsGroup.NOTES, R.string.what_did_i_do_title, R.string.what_did_i_do_subtitle),
    MEMORY(SettingsGroup.NOTES, R.string.nav_memory),
    GAPS(SettingsGroup.NOTES, R.string.gaps_title),
    OWN_TOOLS(SettingsGroup.NOTES, R.string.own_title),
    EXAM(SettingsGroup.NOTES, R.string.exam_title),
    SUBAGENT_TEMPLATES(SettingsGroup.NOTES, R.string.subagent_templates_title),
    ARCHIVE_SEARCH(SettingsGroup.NOTES, R.string.archive_search_title, R.string.archive_search_subtitle),
    USAGE(SettingsGroup.NOTES, R.string.settings_usage),
}

/** The subjects of the settings home. */
val HOME_SUBJECTS: List<SettingsGroup> = SettingsGroup.entries - setOf(SettingsGroup.AREAS, SettingsGroup.NOTES)

/** The page a subject's row opens. */
fun SettingsGroup.mainPage(): SettingsPage = SettingsPage.entries.first { it.group == this }

/** What stands behind the rows of a page that itself is one sentence (maketler-13). */
enum class SettingsPart(
    val page: SettingsPage,
    @StringRes val title: Int,
) {
    MODEL_SERVICES(SettingsPage.MODELS, R.string.model_part_services),
    MODEL_OTHER(SettingsPage.MODELS, R.string.model_part_other),
    FUTURES_KEYS(SettingsPage.FUTURES, R.string.vd_part_keys),
    FUTURES_LIMITS(SettingsPage.FUTURES, R.string.vd_part_limits),
    FUTURES_RULES(SettingsPage.FUTURES, R.string.vd_part_rules),
    ASK_LOCKS(SettingsPage.SECURITY, R.string.ask_part_locks),
    ASK_NEVER(SettingsPage.SECURITY, R.string.security_hardline_header),
    LOOK_RIGHTS(SettingsPage.APP_ACCESS, R.string.look_part_rights),
    WATCH_OFTEN(SettingsPage.PROACTIVE, R.string.tell_part_often),
    WATCH_CARDS(SettingsPage.PROACTIVE, R.string.tell_part_cards),
    TALK_VOICE(SettingsPage.CONVERSATION, R.string.talk_part_voice),
    TALK_LIVE(SettingsPage.CONVERSATION, R.string.live_set_title),
    TALK_ROLE(SettingsPage.CONVERSATION, R.string.assistant_role_title),
    TALK_OLD(SettingsPage.CONVERSATION, R.string.talk_archive_title),
}

/** Searchable rows that stand inside a part of their page. */
val SETTINGS_PART_ITEMS: Map<Int, SettingsPart> =
    mapOf(
        SettingsPart.MODEL_SERVICES to listOf(R.string.model_add),
        SettingsPart.MODEL_OTHER to listOf(R.string.model_role_vision, R.string.model_role_light),
        SettingsPart.FUTURES_KEYS to listOf(R.string.futures_keys, R.string.futures_demo_keys, R.string.futures_day_start_status_title),
        SettingsPart.FUTURES_LIMITS to
            listOf(R.string.fut_limits_daily, R.string.fut_limits_drawdown, R.string.fut_limits_leverage, R.string.futures_fixed_limits),
        SettingsPart.FUTURES_RULES to
            listOf(
                R.string.futures_scan_enabled, R.string.rule_history_title, R.string.futures_active_rules,
                R.string.futures_advanced_edit, R.string.futures_watched,
            ),
        SettingsPart.ASK_LOCKS to listOf(R.string.unlock_title, R.string.vault_title, R.string.settings_otp_offer),
        SettingsPart.ASK_NEVER to listOf(R.string.security_hardline),
        SettingsPart.LOOK_RIGHTS to
            listOf(
                R.string.settings_calendar, R.string.settings_calendar_write, R.string.settings_contacts, R.string.settings_sms,
                R.string.settings_call_log,
            ),
        SettingsPart.WATCH_OFTEN to
            listOf(PR.string.mind_night, PR.string.mind_day_wakes, PR.string.proactive_requests_cap),
        SettingsPart.WATCH_CARDS to
            listOf(
                PR.string.proactive_cards, PR.string.proactive_source_campaigns, PR.string.proactive_watchers,
                PR.string.proactive_watch_trends, PR.string.proactive_watch_earnings, PR.string.proactive_muted,
            ),
        SettingsPart.TALK_VOICE to
            listOf(
                R.string.voice_silence_send, R.string.voice_hands_free, R.string.voice_read_title, R.string.voice_mode_title,
                R.string.voice_narration_title, R.string.voice_barge_in, R.string.wake_title,
            ),
        SettingsPart.TALK_LIVE to listOf(R.string.live_set_minutes, R.string.live_set_quick, R.string.live_set_behind, R.string.live_set_touch),
        SettingsPart.TALK_OLD to listOf(R.string.talk_archive),
    ).flatMap { (part, items) -> items.map { it to part } }.toMap()

/** The name of each health measurement on screens (ADR-0045). */
val HEALTH_METRIC_LABELS: Map<dev.clavent.health.HealthMetric, Int> =
    dev.clavent.health.HealthMetric.entries.associateWith {
        when (it) {
            dev.clavent.health.HealthMetric.BLOOD_PRESSURE -> R.string.health_metric_blood_pressure
            dev.clavent.health.HealthMetric.PULSE -> R.string.health_metric_pulse
            dev.clavent.health.HealthMetric.SPO2 -> R.string.health_metric_spo2
            dev.clavent.health.HealthMetric.GLUCOSE -> R.string.health_metric_glucose
            dev.clavent.health.HealthMetric.WEIGHT -> R.string.health_metric_weight
            dev.clavent.health.HealthMetric.HEIGHT -> R.string.health_metric_height
            dev.clavent.health.HealthMetric.WATER -> R.string.health_metric_water
            dev.clavent.health.HealthMetric.STEPS -> R.string.health_metric_steps
            dev.clavent.health.HealthMetric.SLEEP -> R.string.health_metric_sleep
        }
    }

/** Searchable setting titles inside each page (existing strings), so search can land in a sub page. */
val SETTINGS_ITEMS: Map<SettingsPage, List<Int>> =
    mapOf(
        SettingsPage.MODELS to
            listOf(
                R.string.model_part_services, R.string.model_part_other, R.string.model_effort,
                R.string.model_backups, R.string.model_add, R.string.model_role_vision, R.string.model_role_light,
            ),
        SettingsPage.DECISION to
            listOf(
                R.string.decision_filter, R.string.decision_state, R.string.decision_tap, R.string.decision_intent,
                R.string.nav_routes, R.string.decision_try,
            ),
        SettingsPage.USAGE to listOf(R.string.settings_usage),
        SettingsPage.GAPS to listOf(R.string.gaps_title, R.string.gaps_up_title),
        SettingsPage.OWN_TOOLS to listOf(R.string.own_title),
        SettingsPage.EXAM to listOf(R.string.exam_title, R.string.exam_auto),
        SettingsPage.MAIL to listOf(R.string.mail_title, R.string.mail_address),
        SettingsPage.PHONE_CONTROL to
            listOf(
                R.string.phone_connections, R.string.phone_usage_access, R.string.phone_layer_order,
                R.string.set_permissions, R.string.perm_a11y, R.string.perm_listener, R.string.perm_overlay,
                R.string.perm_notifications, R.string.perm_files, R.string.set_background, R.string.bg_health_battery,
                R.string.bg_health_autostart, R.string.guard_a11y, R.string.set_capabilities,
                R.string.settings_privileged_backend, R.string.settings_privileged_backend_shizuku,
                R.string.settings_privileged_backend_self_adb, R.string.settings_privileged_backend_both,
            ),
        SettingsPage.PROACTIVE to
            listOf(
                PR.string.proactive_title, PR.string.mind_night, PR.string.mind_day_wakes, PR.string.proactive_requests_cap, PR.string.mind_data,
                PR.string.mind_area_budget, PR.string.mind_area_calendar, PR.string.mind_area_futures,
                PR.string.mind_area_health, PR.string.mind_area_messages, PR.string.mind_area_screen,
                PR.string.proactive_cards, PR.string.proactive_source_campaigns, PR.string.proactive_watchers,
                PR.string.proactive_watch_trends, PR.string.proactive_watch_earnings, PR.string.proactive_muted,
            ),
        SettingsPage.GOALS to
            listOf(
                R.string.goals_set_read, R.string.goals_set_remind, R.string.goals_set_calendar, R.string.goals_set_draft,
                R.string.goals_set_health, R.string.goals_set_menu, R.string.goals_set_day, R.string.goals_set_goal, R.string.goals_set_ask,
            ),
        SettingsPage.MCP_SKILLS to
            listOf(
                R.string.mcp_skills_skills,
                R.string.mcp_phone_header, R.string.mcp_remote_header, R.string.rotate_token,
            ),
        SettingsPage.APP_ACCESS to
            listOf(
                R.string.access_section_other, R.string.finance_exempt_title, R.string.look_part_rights, R.string.settings_calendar,
                R.string.settings_calendar_write, R.string.settings_contacts, R.string.settings_sms, R.string.settings_call_log,
            ),
        SettingsPage.APPROVALS to listOf(R.string.grants_active, R.string.security_quiet_window),
        SettingsPage.TELL to
            listOf(PR.string.proactive_enabled, R.string.quiet_hours, R.string.notify_quiet_approvals, R.string.notify_all, R.string.bubble_label),
        SettingsPage.CONVERSATION to
            listOf(
                R.string.talk_personality, R.string.talk_language, R.string.settings_user_name, R.string.set_speak,
                R.string.talk_part_voice, R.string.voice_silence_send, R.string.voice_hands_free, R.string.voice_read_title,
                R.string.voice_mode_title, R.string.voice_narration_title, R.string.voice_barge_in, R.string.wake_title,
                R.string.live_set_minutes, R.string.live_set_quick, R.string.live_set_behind, R.string.live_set_touch,
                R.string.assistant_role_title, R.string.talk_archive,
            ),
        SettingsPage.APPEARANCE to
            listOf(R.string.set_appearance, R.string.settings_launch_screen, R.string.screen_look_preview_label),
        SettingsPage.NOTIFICATIONS to
            listOf(
                R.string.notify_channels, R.string.notify_read_title, R.string.settings_sugg_notify, R.string.invest_alerts,
                R.string.notify_group_task, R.string.notify_group_other, R.string.settings_sugg_reset,
            ),
        SettingsPage.FUTURES to
            listOf(
                R.string.vd_part_keys, R.string.vd_part_limits, R.string.vd_part_rules, R.string.futures_keys, R.string.futures_demo_keys,
                R.string.futures_day_start_status_title, R.string.fut_limits_daily, R.string.fut_limits_drawdown,
                R.string.fut_limits_leverage, R.string.futures_fixed_limits, R.string.futures_scan_enabled, R.string.rule_history_title,
                R.string.futures_active_rules, R.string.futures_advanced_edit, R.string.futures_watched,
            ),
        SettingsPage.BUDGET to listOf(R.string.mm_hide_title),
        SettingsPage.HEALTH to listOf(R.string.settings_health_track, R.string.settings_health_auto, R.string.settings_water_ask) + HEALTH_METRIC_LABELS.values,
        SettingsPage.SPORTS to listOf(R.string.settings_sports_team, R.string.settings_sports_alerts, R.string.settings_sports_lock),
        SettingsPage.SECURITY to
            listOf(
                R.string.security_approval_mode, R.string.security_hardline, R.string.ask_part_locks, R.string.unlock_title,
                R.string.vault_title, R.string.settings_otp_offer,
            ),
        SettingsPage.DIAGNOSTICS to
            listOf(
                R.string.tab_diag, R.string.engine_repair, R.string.agent_perf_title,
                R.string.diag_layers, R.string.diag_log_title, R.string.diag_crashes_title,
            ),
        SettingsPage.EXPORT to
            listOf(
                R.string.nav_budget, R.string.health_doctor, R.string.tab_diag, R.string.backup_page_title,
            ),
        SettingsPage.API_KEYS to
            listOf(
                R.string.api_keys_key_label, R.string.api_service_daily_label, R.string.api_service_warning,
            ),
        SettingsPage.ABOUT to
            listOf(
                R.string.about_oss, R.string.about_tour, R.string.about_setup, R.string.release_notes_title,
                R.string.licences_title, R.string.privacy_title, R.string.feedback_title, R.string.coffee_title,
            ),
        SettingsPage.RELEASE_NOTES to
            listOf(R.string.release_notes_title, R.string.release_notes_installed, R.string.release_notes_latest),
        SettingsPage.LICENSES to
            listOf(R.string.licences_title, R.string.licences_intro, R.string.licences_license),
        SettingsPage.PRIVACY to
            listOf(
                R.string.privacy_title, R.string.privacy_on_device_title, R.string.privacy_leaves_title,
                R.string.privacy_never_title, R.string.privacy_row_screen_memory,
            ),
        SettingsPage.COFFEE to
            listOf(R.string.coffee_buy, R.string.coffee_given),
        SettingsPage.FEEDBACK to
            listOf(R.string.feedback_title, R.string.feedback_body, R.string.feedback_prepare),
        SettingsPage.WHAT_DID_I_DO to
            listOf(
                // Filter chips are not settings rows; search lands on the page title.
                R.string.what_did_i_do_title,
            ),
        SettingsPage.ARCHIVE_SEARCH to listOf(R.string.archive_search_title),
        SettingsPage.SUBAGENT_TEMPLATES to listOf(R.string.subagent_templates_title),
        SettingsPage.AGENT_LIMITS to
            listOf(
                R.string.agent_limit_phone_shape, R.string.agent_limit_phone_similar,
                R.string.agent_limit_phone_window, R.string.agent_limit_phone_turn,
                R.string.agent_limit_read_shape, R.string.agent_limit_read_similar,
                R.string.agent_limit_read_window, R.string.agent_limit_read_turn,
                R.string.agent_limit_write_shape, R.string.agent_limit_write_similar,
                R.string.agent_limit_write_window, R.string.agent_limit_write_turn,
                R.string.agent_limit_outward_shape, R.string.agent_limit_outward_similar,
                R.string.agent_limit_outward_window, R.string.agent_limit_outward_turn,
                R.string.agent_limit_outward_shared_window, R.string.agent_limit_outward_shared_turn,
                R.string.agent_limit_step, R.string.agent_limit_loop_timeout, R.string.agent_limit_browser_idle,
                R.string.agent_limit_subagent_depth, R.string.agent_limit_subagent_parallel,
            ),
    )

/**
 * Old section names (before the Mika merge) that no row shows any more: searching them still opens their page (no row
 * to land on). E8: kept apart from [SETTINGS_ITEMS], whose entries must be visible rows.
 */
val SETTINGS_ALIASES: Map<SettingsPage, List<Int>> =
    mapOf(
        SettingsPage.MODELS to listOf(R.string.settings_model_services),
        SettingsPage.SECURITY to
            listOf(
                R.string.set_security, R.string.settings_chat, R.string.work_mode_label, R.string.work_mode_ask,
                R.string.work_mode_autonomous, R.string.full_approval_label,
            ),
        SettingsPage.APP_ACCESS to listOf(R.string.access_title),
        SettingsPage.TELL to listOf(R.string.set_entry, R.string.settings_page_notifications, R.string.settings_page_bubble),
        SettingsPage.CONVERSATION to listOf(R.string.settings_page_talk, R.string.settings_assistant),
        SettingsPage.WHAT_DID_I_DO to listOf(R.string.security_audit_title),
        SettingsPage.PHONE_CONTROL to listOf(R.string.settings_page_phone_control),
        SettingsPage.MCP_SKILLS to listOf(R.string.mcp_skills_title),
        SettingsPage.DIAGNOSTICS to listOf(R.string.settings_advanced),
        SettingsPage.AUTOMATION to listOf(R.string.tab_automation),
        SettingsPage.MEMORY to listOf(R.string.learning_memory_title, R.string.mem_title),
        SettingsPage.MINI_APPS to listOf(R.string.mini_apps),
    )

/** A search result: the page, and the matching setting inside it (null when the page title itself matched). */
data class SearchHit(
    val page: SettingsPage,
    @StringRes val item: Int?,
)

/** Case- and diacritic-insensitive search over page titles and settings, folded with [locale]. */
fun searchSettings(
    query: String,
    text: (Int) -> String,
    locale: Locale,
): List<SearchHit> {
    val q = foldSearchText(query.trim(), locale)
    if (q.isEmpty()) return emptyList()

    fun hit(id: Int) = foldSearchText(text(id), locale).contains(q)
    val pages = SettingsPage.entries.filter { hit(it.title) }.map { SearchHit(it, null) }
    val items =
        SettingsPage.entries.flatMap { p ->
            (SETTINGS_ITEMS[p].orEmpty() + SETTINGS_ALIASES[p].orEmpty()).filter { it != p.title && hit(it) }.map { SearchHit(p, it) }
        }
    return pages + items
}

/** Short token count for a status column: 950, 41K, 1.2M (dot decimal, locale-independent). */
fun compactCount(n: Long): String =
    when {
        n >= 1_000_000 -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
        n >= 1_000 -> "${n / 1_000}K"
        else -> n.toString()
    }

/**
 * Folds [text] for search: lower-cases with [locale], then maps Turkish letters to ASCII
 * (ç→c, ğ→g, ı→i, ö→o, ş→s, ü→u, and i with combining dot to i), so `ISIK`, `ışık` and
 * `isik` all fold alike.
 */
fun foldSearchText(
    text: String,
    locale: Locale,
): String =
    text.lowercase(locale)
        .replace("ç", "c")
        .replace("ğ", "g")
        .replace("ı", "i")
        .replace("i\u0307", "i")
        .replace("ö", "o")
        .replace("ş", "s")
        .replace("ü", "u")

/** Providers the user can actually call: no key needed, or a key is stored ([hasKey] is presence-only). */
internal fun usableProviderCount(
    definitions: List<dev.clavent.engine.ProviderSpec>,
    hasKey: (String) -> Boolean,
): Int = definitions.count { !it.requiresKey || hasKey(it.id) }
