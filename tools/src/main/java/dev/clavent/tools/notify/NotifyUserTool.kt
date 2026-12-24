package dev.clavent.tools.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The pure, Android-free part of `notify_user`: argument limits and the notification spec.
 * The tool fails overlong input instead of posting it; [build] still truncates defensively
 * so a spec can never exceed the channel limits, whatever its caller.
 */
object NotifyUserSpec {
    /** The existing "tasks" channel (NotificationChannels in :app, created there at start). */
    const val CHANNEL_ID = "tasks"
    const val MAX_TITLE_LENGTH = 80
    const val MAX_TEXT_LENGTH = 500

    data class NotificationSpec(
        val channelId: String,
        val title: String,
        val text: String,
    )

    fun validated(
        title: String?,
        text: String?,
    ): NotificationSpec {
        val cleanTitle = title?.trim().orEmpty()
        val cleanText = text?.trim().orEmpty()
        val error =
            when {
                cleanTitle.isEmpty() -> "title is required"
                cleanTitle.length > MAX_TITLE_LENGTH -> "title must be at most $MAX_TITLE_LENGTH characters"
                cleanText.isEmpty() -> "text is required"
                cleanText.length > MAX_TEXT_LENGTH -> "text must be at most $MAX_TEXT_LENGTH characters"
                else -> null
            }
        if (error != null) throw ToolArgumentException(error)
        return NotificationSpec(CHANNEL_ID, cleanTitle, cleanText)
    }

    fun build(
        title: String,
        text: String,
    ): NotificationSpec =
        NotificationSpec(
            CHANNEL_ID,
            title.trim().take(MAX_TITLE_LENGTH),
            text.trim().take(MAX_TEXT_LENGTH),
        )

    /** A stable id in the notify_user range, so the same message replaces itself instead of stacking. */
    fun notificationId(spec: NotificationSpec): Int {
        val mixed = spec.title.hashCode() * HASH_MULTIPLIER + spec.text.hashCode()
        return NOTIFICATION_BASE + (mixed and ID_MASK)
    }

    private const val NOTIFICATION_BASE = 900_000
    private const val ID_MASK = 0x3FF
    private const val HASH_MULTIPLIER = 31
}

/**
 * `notify_user`: shows the user a notification of this app (for connector steps and tasks that
 * need to tell the user something). Unlike the `notif_*` tools it acts on nothing of other apps
 * and sends nothing outward. The [post] seam does the Android work; [tasksOn] is the app's
 * "tasks" notification-kind gate (off means the user does not want these shown).
 */
class NotifyUserTool(
    private val post: (NotifyUserSpec.NotificationSpec) -> Boolean,
    private val tasksOn: () -> Boolean = { true },
) : SimpleTool(
        name = "notify_user",
        group = "notify",
        risk = Risk.WRITE,
        description =
            "Show the user a notification on this phone (title and text, shown to the user only; " +
                "nothing is sent anywhere). Use it when the user should be told something, above all as a " +
                "step of a connector or automation (e.g. when its trigger fired or a check came out). " +
                "Tapping the notification opens Clavent. This is not notif_read/notif_reply: those act on " +
                "other apps' notifications.\n" +
                "Policy: may ask.",
        build = {
            string(
                "title",
                "Notification title, at most ${NotifyUserSpec.MAX_TITLE_LENGTH} characters",
                required = true,
            )
            string(
                "text",
                "Notification text, at most ${NotifyUserSpec.MAX_TEXT_LENGTH} characters",
                required = true,
            )
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val spec = NotifyUserSpec.validated(args.reqStr("title"), args.reqStr("text"))
        return when {
            !tasksOn() -> ToolResult("Task notifications are off, so nothing was shown.", Effect.NEEDS_USER)
            !post(spec) -> ToolResult("The notification could not be shown (notifications are off).", Effect.FAILED)
            else -> ToolResult("Notification posted to Android.", Effect.CHANGED)
        }
    }

    /** The approval card shows the title (the user is approving what they will see); the body stays out of it. */
    override fun summarize(args: JsonObject): String {
        val title = (args["title"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        return if (title.isEmpty()) "notify_user" else "notify_user: $title"
    }
}

/** The Android seams of `notify_user`, supplied by the app: icon, tap target, channel name, quiet rule. */
data class NotifyUserAndroid(
    val iconRes: Int,
    val openIntent: (Context) -> Intent,
    val channelNameRes: Int,
    val quiet: () -> Boolean = { false },
)

/**
 * Registers `notify_user` with the Android poster wired in. [tasksOn] is the app's "tasks"
 * notification-kind gate; [NotifyUserAndroid.quiet] mirrors the tasks channel's quiet-hours
 * rule (posted silently in quiet hours, like task results).
 */
fun notifyUserTools(
    context: Context,
    android: NotifyUserAndroid,
    tasksOn: () -> Boolean = { true },
): List<PhoneTool> =
    listOf(
        NotifyUserTool(
            post = { spec -> postNotifyUser(context, spec, android) },
            tasksOn = tasksOn,
        ),
    )

private fun postNotifyUser(
    context: Context,
    spec: NotifyUserSpec.NotificationSpec,
    android: NotifyUserAndroid,
): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java)
    if (manager == null || !manager.areNotificationsEnabled()) return false
    manager.createNotificationChannel(
        NotificationChannel(
            spec.channelId,
            context.getString(android.channelNameRes),
            NotificationManager.IMPORTANCE_DEFAULT,
        ),
    )
    // Android may silently discard notify() on a blocked channel even with app notifications enabled.
    val channel = manager.getNotificationChannel(spec.channelId) ?: return false
    if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    if (channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true) return false
    val open =
        PendingIntent.getActivity(
            context,
            NOTIFY_USER_REQUEST,
            android.openIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val builder =
        NotificationCompat.Builder(context, spec.channelId)
            .setSmallIcon(android.iconRes)
            .setContentTitle(spec.title)
            .setContentText(spec.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(spec.text))
            .setContentIntent(open)
            .setAutoCancel(true)
    if (android.quiet()) builder.setSilent(true)
    // The title/text never reach a log line (rule 6); a failure only says "could not be shown".
    return runCatching { manager.notify(NotifyUserSpec.notificationId(spec), builder.build()) }.isSuccess
}

private const val NOTIFY_USER_REQUEST = 47
