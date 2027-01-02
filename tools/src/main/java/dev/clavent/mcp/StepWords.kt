package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/** A step in words; [app] fills the sentence of [StepWord.OPEN_OF]. */
data class Saying(
    val word: StepWord,
    val app: String? = null,
)

/**
 * Every tool call as one short sentence for the bubble, the notification and the live strip. It is made from the
 * tool's name alone; of the arguments only the name of an opened app is used, so nothing typed, tapped, searched or
 * paid shows up. A tool nobody named here still reads as a sentence, never as its id.
 */
object StepWords {
    /** Longest sentence the pill shows without cutting it. */
    const val MAX_CHARS = 26

    private const val PHONE = "mcp__phone__"
    private val packageName = Regex("""[a-z][a-z0-9_]*(\.[a-zA-Z0-9_]+)+""")
    private val appName = Regex("""[\p{L}\p{N}][\p{L}\p{N} .&+'’-]*""")
    private val looks =
        setOf(
            "status", "list", "read", "search", "find", "history", "info", "stats", "events", "balance", "goals", "outlook", "plan",
            "query", "week", "labs", "notes", "account", "report", "lessons", "detail", "lab", "timeline", "semantic", "free",
        )

    private val named: Map<String, StepWord> =
        buildMap {
            fun say(
                word: StepWord,
                vararg tools: String,
            ) = tools.forEach { put(it, word) }
            say(StepWord.SCREEN_READ, "screen_read", "screen_ocr")
            say(StepWord.SCREEN_SHOT, "screen_capture")
            say(StepWord.SCREEN_FIND, "screen_find_text")
            say(StepWord.SCREEN_TAP, "screen_tap")
            say(StepWord.SCREEN_TYPE, "screen_type")
            say(StepWord.SCREEN_MOVE, "screen_scroll", "screen_swipe", "screen_drag")
            say(StepWord.SCREEN_ZOOM, "screen_pinch")
            say(StepWord.SCREEN_KEY, "screen_key")
            say(StepWord.SCREEN_WAIT, "screen_wait")
            say(StepWord.SCREEN_GIVE, "screen_handoff")
            say(StepWord.OPEN_PAGE, "app_open_screen", "key_ask")
            say(StepWord.APP_CLOSE, "app_force_stop")
            say(StepWord.APP_UPDATE, "app_update_install")
            say(StepWord.MESSAGE_WAIT, "notif_wait")
            say(StepWord.MESSAGE_SEND, "notif_reply", "sms_send")
            say(StepWord.NOTICE_CLEAR, "notif_dismiss")
            say(StepWord.NOTICE_SEND, "notify_user")
            say(StepWord.MESSAGES, "sms_read")
            say(StepWord.CALLS, "call_log", "call_log_read")
            say(StepWord.MEDIA, "media_control")
            say(StepWord.PHONE_SET, "volume_set", "brightness_set", "dnd_set", "radio_set", "flashlight")
            say(StepWord.SECRET_FILL, "otp_fill", "password_fill")
            say(StepWord.WEB_SEARCH, "web_search", "websearch")
            say(StepWord.WEB_READ, "web_fetch", "webfetch", "browser_open", "browser_read")
            say(StepWord.WEB_USE, "browser_click", "browser_fill")
            say(StepWord.SERVICE, "api_services", "api_service_propose", "api_service_delete")
            say(StepWord.SERVICE, "site_api_delete", "site_api_save", "site_api_repair")
            say(StepWord.SERVICE, "media_end_list", "media_end_save", "media_end_remove")
            say(StepWord.SERVICE, "provider_list", "provider_test", "provider_assign_role", "mcp_server_status")
            say(StepWord.FILES, "read", "read_file", "glob", "grep", "ls", "file_hashes")
            say(StepWord.FILES, "document_text", "diff_check", "diff_create", "workspace_status")
            say(StepWord.FILE_WRITE, "write", "edit", "multi_edit", "write_file", "edit_file", "file_write")
            say(
                StepWord.FILES_CHANGE,
                "apply_patch",
                "diff_apply",
                "archive_create",
                "archive_extract",
                "workspace_snapshot",
                "workspace_rollback",
                "workspace_release",
            )
            say(StepWord.DOCUMENT, "doc_create", "document_create")
            say(StepWord.CHART, "image_chart")
            say(StepWord.PICTURE, "image_transform", "media_generate_image")
            say(StepWord.VIDEO, "media_generate_video", "media_video_status", "video_assemble")
            say(StepWord.PHOTOS, "image_ocr", "gallery_list", "read_image", "view_image")
            say(StepWord.HELPER, "agent_run", "agent_list")
            say(StepWord.RESULT, "task_done")
            say(StepWord.ANSWER_WAIT, "ask_user", "question")
            say(StepWord.APPROVAL_WAIT, "approve", "approval_status")
            say(StepWord.MEMORY, "archive_search", "saved_search", "screen_memory_search_semantic")
            say(StepWord.PRICES, "fund_prices", "price_alert_list")
            say(StepWord.PRICE_ALERT, "price_alert_create", "price_alert_delete")
            say(StepWord.PHONE_LOOK, "doctor", "log_read", "media_status", "quota_status", "permission_status", "tool_catalog")
            say(StepWord.UNDO, "undo")
        }

    fun of(
        tool: String,
        args: JsonObject,
        appLabel: (String) -> String? = { null },
    ): Saying {
        val name = plain(tool)
        return when {
            isLinked(tool) -> Saying(StepWord.LINKED)
            name == "app_open" -> opening(args, appLabel)
            else -> Saying(named[name] ?: area(name) ?: StepWord.OTHER)
        }
    }

    /** The sentence, with an app's name only while it still fits; [res] resolves a string id with its arguments. */
    fun say(
        saying: Saying,
        res: (Int, Array<out Any>) -> String,
        done: Boolean = false,
    ): String {
        val word = saying.word
        val app = saying.app ?: return res(if (done) word.did else word.now, emptyArray())
        return res(if (done) word.did else word.now, arrayOf(app)).takeIf { it.length <= MAX_CHARS } ?: say(Saying(StepWord.OPEN), res, done)
    }

    private fun isLinked(tool: String) = tool.startsWith("mcp__") && !tool.startsWith(PHONE)

    private fun plain(tool: String) = tool.removePrefix(PHONE).removePrefix("dsh_").lowercase(Locale.ROOT)

    private fun opening(
        args: JsonObject,
        appLabel: (String) -> String?,
    ): Saying {
        fun text(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val asked = text("package") ?: text("name")
        val app = if (asked != null && packageName.matches(asked)) appLabel(asked) else asked
        val shown = app?.takeIf { appName.matches(it) }?.replaceFirstChar { it.titlecase(Locale.ROOT) }
        return when {
            shown != null -> Saying(StepWord.OPEN_OF, shown)
            text("uri") != null -> Saying(StepWord.OPEN_LINK)
            else -> Saying(StepWord.OPEN)
        }
    }

    /** By the first word of the name, so a tool added later to a known area already has its sentence. */
    @Suppress("CyclomaticComplexMethod")
    private fun area(name: String): StepWord? {
        val look = name.substringAfter('_', "").split('_').any { it in looks }
        return when (name.substringBefore('_')) {
            "screen" -> StepWord.SCREEN_SERIES
            "app" -> StepWord.APPS
            "notif" -> StepWord.NOTICES
            "mail" -> StepWord.MAIL
            "contact" -> StepWord.CONTACTS
            "clipboard" -> StepWord.CLIPBOARD
            "device", "usage", "battery" -> StepWord.PHONE_LOOK
            "bash", "pwsh", "shell", "terminal", "termux", "adb", "android" -> StepWord.COMMAND
            "web", "browser" -> StepWord.WEB_READ
            "api", "site" -> StepWord.SITE_DATA
            "file" -> if (look) StepWord.FILES else StepWord.FILES_CHANGE
            "data" -> StepWord.DATA
            "todo", "todowrite" -> StepWord.PLAN
            "subagent", "agent", "delegate" -> StepWord.HELPER
            "skill" -> StepWord.SKILL
            "calendar" -> if (look) StepWord.CALENDAR else StepWord.CALENDAR_CHANGE
            "budget", "deposit" -> if (look) StepWord.BUDGET else StepWord.BUDGET_CHANGE
            "portfolio" -> if (look) StepWord.INVEST else StepWord.INVEST_CHANGE
            "market", "price", "fund" -> StepWord.PRICES
            "futures" -> if (look) StepWord.FUTURES else StepWord.FUTURES_CHANGE
            "goal" -> if (look) StepWord.GOALS else StepWord.GOAL_CHANGE
            "health" -> if (look) StepWord.HEALTH else StepWord.HEALTH_CHANGE
            "sports" -> StepWord.SPORTS
            "memory" -> if (look) StepWord.MEMORY else StepWord.MEMORY_CHANGE
            "list" -> if (look) StepWord.LISTS else StepWord.LIST_CHANGE
            "gap" -> StepWord.MEMORY
            "task", "connector" -> if (look) StepWord.TASKS else StepWord.TASK_CHANGE
            "exam" -> StepWord.EXAMS
            "social" -> StepWord.POSTS
            "area" -> StepWord.AREA
            "card" -> StepWord.CARD
            "country" -> StepWord.COUNTRY
            "crew" -> StepWord.CREW
            "contribute" -> StepWord.CONTRIBUTE
            "opp" -> StepWord.CHANCES
            "proactive" -> StepWord.IDEAS
            "miniapp" -> StepWord.MINI_APP
            "own" -> StepWord.OWN_TOOL
            else -> null
        }
    }
}
