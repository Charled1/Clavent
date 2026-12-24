package dev.clavent.tools.comms

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.annotation.StringRes
import dev.clavent.tools.R
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult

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

