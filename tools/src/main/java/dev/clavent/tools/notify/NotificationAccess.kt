package dev.clavent.tools.notify

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult

/**
 * True only when this app may receive notifications: the user enabled notification
 * access for it AND the system bound our listener. Granted-but-unbound (dropped by
 * the system, the KeepAlive watchdog rebinds it) reads as not ready, never as
 * "there are no notifications" (2.0 report item 24).
 */
fun notificationAccessOk(context: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName) &&
        PhoneNotificationListener.instance != null

/**
 * Model-facing explanation shared by `notif_read` / `notif_wait` when access is
 * missing. Says how to enable it and forbids the "no notifications" reading, so
 * the agent asks the user instead of reporting an empty shade.
 */
const val NOTIFICATION_ACCESS_OFF_TEXT =
    "Notification access is off for Clavent (or its listener is not connected), so no notifications can be received " +
        "right now. Ask the user to enable it: Settings > Notification access > Clavent. " +
        "Do not report that there are no notifications."

internal fun notificationAccessOffResult(): ToolResult = ToolResult(NOTIFICATION_ACCESS_OFF_TEXT, Effect.NEEDS_USER)

/** The gate both read tools run first: null lets the tool proceed, a result is returned as-is. */
internal fun notificationAccessGate(accessOk: Boolean): ToolResult? {
    return if (accessOk) null else notificationAccessOffResult()
}
