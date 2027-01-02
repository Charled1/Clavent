package dev.clavent.tools.comms

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.core.app.NotificationManagerCompat
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.R
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.tools.screen.currentAccessibilityState
import dev.clavent.tools.system.usageAccessGranted
import kotlinx.coroutines.currentCoroutineContext

/**
 * ADR-0044: a tool that needs a runtime permission asks for it on first use. The phone shows Android's own dialog
 * (this activity only hosts it); the tool answers NEEDS_USER and the agent tries again once the user allowed.
 * Only the permissions listed here can be asked this way. Tasarım 5: our own one-line reason comes first ("Şimdi değil" /
 * "İzin ver"); a permission declined there is not asked again that day ([PermissionDeclines]).
 */
object PermissionGate {
    val ALLOWED =
        setOf(
            Manifest.permission.READ_SMS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
            Manifest.permission.READ_CONTACTS,
        )

    /** One-sentence reason shown on the explanation sheet before Android's own dialog. */
    @StringRes
    fun reasonRes(perm: String): Int? =
        when (perm) {
            Manifest.permission.READ_SMS -> R.string.perm_reason_sms
            Manifest.permission.READ_CALL_LOG -> R.string.perm_reason_call_log
            Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR -> R.string.perm_reason_calendar
            Manifest.permission.READ_CONTACTS -> R.string.perm_reason_contacts
            else -> null
        }

    fun declinedText(what: String): String =
        "PERMISSION_DECLINED: the user said not now to access to $what today. Do not ask for it again today; try another way without it, or tell the user what you could not do."

    /** What a card in the chat can ask for, by the word its line carries (ADR-0152), and how the agent hears of it. */
    private class Asked(
        val what: String,
        vararg val perms: String,
        /** Android has no question of its own for this one: the page in its settings where the user turns it on. */
        val page: String? = null,
    )

    private val CARDS =
        mapOf(
            "calendar" to Asked("the calendar", Manifest.permission.READ_CALENDAR),
            "calendar_write" to Asked("the calendar", Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
            "sms" to Asked("SMS messages", Manifest.permission.READ_SMS),
            "calls" to Asked("the call log", Manifest.permission.READ_CALL_LOG),
            "contacts" to Asked("the contacts", Manifest.permission.READ_CONTACTS),
            "files" to Asked("the files and photos on the phone", Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            "notifications" to Asked("the notifications", "special.notifications", page = Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
            "screen" to Asked("the screen", "special.screen", page = Settings.ACTION_ACCESSIBILITY_SETTINGS),
            "usage" to Asked("how long each app was used", "special.usage", page = Settings.ACTION_USAGE_ACCESS_SETTINGS),
        )

    private val SCREEN =
        setOf(
            "screen_read", "screen_tap", "screen_type", "screen_swipe", "screen_drag", "screen_pinch", "screen_find_text", "screen_scroll",
            "screen_key", "screen_wait", "screen_capture", "screen_ocr", "screen_handoff", "screen_do", "otp_fill", "password_fill",
        )

    private val FILES =
        setOf(
            "file_list", "file_read", "file_search", "file_stats", "file_move", "file_delete", "file_restore", "file_write", "file_hashes",
            "gallery_list", "document_text", "document_create", "doc_create", "image_transform", "image_chart", "data_summary",
            "archive_create", "archive_extract", "diff_create", "diff_check", "diff_apply", "video_assemble",
            "media_generate_image", "media_generate_video", "media_video_status", "media_end_save",
        )

    /** Which card a tool may need; null for one that needs no permission of Android. */
    fun kindOf(tool: String): String? =
        when (tool.substringAfterLast("__")) {
            "calendar_free", "calendar_events" -> "calendar"
            "calendar_add", "calendar_update", "calendar_delete" -> "calendar_write"
            "sms_read" -> "sms"
            "call_log_read" -> "calls"
            "contact_find", "contact_list" -> "contacts"
            "notif_read", "notif_wait" -> "notifications"
            "usage_stats" -> "usage"
            in FILES -> "files"
            in SCREEN -> "screen"
            else -> null
        }

    fun permissions(kind: String): List<String> = CARDS.getValue(kind).perms.toList()

    /** The settings page the card opens; null when Android asks for it itself. */
    fun pageOf(kind: String): String? = CARDS.getValue(kind).page

    fun given(
        context: Context,
        kind: String,
    ): Boolean =
        when (kind) {
            "notifications" -> NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
            // Held by another tool for a while is not off: nothing is there for the user to turn on.
            "screen" -> context.currentAccessibilityState() != AccessibilityState.OFF
            "usage" -> usageAccessGranted(context)
            else -> permissions(kind).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        }

    private fun enough(
        context: Context,
        kind: String,
        reading: Boolean,
    ): Boolean =
        given(context, kind) ||
            (kind == "files" && reading && context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) ||
            // With Shizuku the tool turns it on itself, after its own question.
            (kind == "usage" && ShizukuShell.refresh() == ShizukuState.READY)

    /**
     * Asked before the user is asked whether the tool may run: a yes to something that cannot work is a yes wasted. Only the
     * chat can draw the card and only background work has nobody to ask; any other caller gets the tool's own answer.
     */
    suspend fun lacking(
        context: Context,
        tool: String,
        reading: Boolean,
    ): String? {
        val kind = kindOf(tool) ?: return null
        if (enough(context, kind, reading)) return null
        val here = currentCoroutineContext()
        if (here[TaskCalls.Grant] == null && here[TaskCalls.Patient] == null) return null
        return card(context, kind).text
    }

    private val CARD_LINE = Regex("""^PERMISSION_CARD ([a-z_]+):""")

    /** The card a finished step is waiting for; null for any other result. */
    fun cardOf(result: String): String? = CARD_LINE.find(result)?.groupValues?.get(1)?.takeIf { it in CARDS }

    /** The step stopped at a missing permission, before it touched anything. */
    fun onlyMissing(result: String): Boolean = cardOf(result) != null || result.startsWith("PERMISSION_DECLINED:") || result.startsWith("PERMISSION_MISSING:")

    /**
     * What a reading tool answers without its permission: in a chat the app draws a card that asks for it, and the question
     * goes on once it is given. Nothing waits inside the call. Background work has nobody to ask.
     */
    suspend fun card(
        context: Context,
        kind: String,
    ): ToolResult {
        val background = currentCoroutineContext()[TaskCalls.Grant] != null
        return ToolResult(cardText(kind, background, PermissionDeclines.of(context).declinedToday(permissions(kind))), Effect.NEEDS_USER)
    }

    fun cardText(
        kind: String,
        background: Boolean,
        declined: Boolean,
    ): String {
        val what = CARDS.getValue(kind).what
        return when {
            background -> "PERMISSION_MISSING: Clavent has no access to $what and nobody is here to give it. Do not guess; say what you could not look up."
            declined -> declinedText(what)
            else ->
                "PERMISSION_CARD $kind: Clavent has no access to $what. The app now shows a card in the chat that asks for it. Say in one short sentence " +
                    "that you need it and end your turn: no guess, no way through Settings. Once the user allows it you are told to go on. " +
                    "If you work for another agent, tell it to call this tool itself."
        }
    }

    fun refusal(perms: List<String>): String? = perms.firstOrNull { it !in ALLOWED }?.let { "$it cannot be asked by a tool" }

    /** null when all of [perms] are granted; otherwise opens the request and says so. */
    fun ensure(
        context: Context,
        perms: List<String>,
        what: String,
    ): ToolResult? {
        val missing = perms.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return null
        refusal(missing)?.let { return ToolResult(it, Effect.FAILED) }
        if (PermissionDeclines.of(context).declinedToday(missing)) return ToolResult(declinedText(what), Effect.NEEDS_USER)
        val opened =
            runCatching {
                context.startActivity(
                    // By class name: the ask activity is app UI (:app), not on this module's classpath (G2/A1).
                    // The extra key must match PermissionAskActivity.EXTRA there.
                    Intent().setClassName(context.packageName, "dev.clavent.tools.comms.PermissionAskActivity")
                        .putExtra("permissions", missing.toTypedArray())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.isSuccess
        return ToolResult(
            if (opened) {
                "PERMISSION_ASKED: Clavent needs access to $what. A short explanation and then Android's permission dialog are now on the phone; tell the user to allow it, then call this tool again."
            } else {
                "PERMISSION_MISSING: Clavent has no access to $what. Ask the user to allow it in Settings → Asistan."
            },
            Effect.NEEDS_USER,
        )
    }
}
