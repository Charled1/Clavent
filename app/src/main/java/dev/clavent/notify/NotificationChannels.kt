package dev.clavent.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.StringRes
import dev.clavent.proactive.R as PR
import dev.clavent.R

/** One notification kind the user sees on Settings › Notifications. [task]: listed under "Task notifications". */
data class NotifyKind(
    val id: String,
    @StringRes val name: Int,
    @StringRes val desc: Int,
    val importance: Int,
    val quietable: Boolean,
    val task: Boolean,
    val mute: Boolean = false,
    val badge: Boolean = true,
)

/**
 * E3: the app's user-facing channels, mirroring exactly how each notifier creates its channel (same id, name and
 * importance), so [ensure] can register them all at start and every row can open its system page before the first post.
 * Android lets only the user change a channel's sound or importance afterwards.
 */
object NotificationChannels {
    private const val DEFAULT = NotificationManager.IMPORTANCE_DEFAULT

    val kinds =
        listOf(
            NotifyKind("approvals", R.string.channel_approvals, R.string.notify_desc_approvals, NotificationManager.IMPORTANCE_HIGH, quietable = false, task = true),
            NotifyKind("tasks", R.string.channel_tasks, R.string.notify_desc_tasks, DEFAULT, quietable = true, task = true),
            NotifyKind(
                "working",
                R.string.working_channel,
                R.string.notify_desc_working,
                NotificationManager.IMPORTANCE_LOW,
                quietable = true,
                task = true,
                mute = true,
                badge = false,
            ),
            NotifyKind("reminders", R.string.channel_reminders, R.string.notify_desc_reminders, DEFAULT, quietable = false, task = true),
            NotifyKind("replies", R.string.channel_replies, R.string.notify_desc_replies, DEFAULT, quietable = false, task = false),
            NotifyKind("proactive", PR.string.channel_proactive, R.string.notify_desc_proactive, DEFAULT, quietable = true, task = false),
            NotifyKind(
                "suggestions",
                R.string.channel_suggestions,
                R.string.notify_desc_suggestions,
                NotificationManager.IMPORTANCE_LOW,
                quietable = true,
                task = false,
                mute = true,
            ),
            NotifyKind(
                "futures_approval",
                R.string.futures_approval_channel,
                R.string.notify_desc_futures_approval,
                NotificationManager.IMPORTANCE_HIGH,
                quietable = false,
                task = false,
            ),
            NotifyKind("futures", R.string.futures_channel, R.string.notify_desc_futures, DEFAULT, quietable = false, task = false),
            NotifyKind("invest", R.string.channel_invest, R.string.notify_desc_invest, DEFAULT, quietable = false, task = false),
            NotifyKind("budget", R.string.channel_budget, R.string.notify_desc_budget, DEFAULT, quietable = true, task = false),
            NotifyKind("health", R.string.channel_health, R.string.notify_desc_health, DEFAULT, quietable = false, task = false),
            NotifyKind(
                "health_danger",
                R.string.channel_health_danger,
                R.string.notify_desc_health_danger,
                NotificationManager.IMPORTANCE_HIGH,
                quietable = false,
                task = false,
            ),
            NotifyKind("sports", R.string.channel_sports, R.string.notify_desc_sports, DEFAULT, quietable = true, task = false),
            NotifyKind(
                "sports_live",
                R.string.channel_sports_live,
                R.string.notify_desc_sports_live,
                NotificationManager.IMPORTANCE_LOW,
                quietable = true,
                task = false,
                mute = true,
                badge = false,
            ),
        )

    fun ensure(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        kinds.forEach { k ->
            manager.createNotificationChannel(
                NotificationChannel(k.id, context.getString(k.name), k.importance).apply {
                    if (k.mute) {
                        setSound(null, null)
                        enableVibration(false)
                    }
                    if (k.id == "futures_approval") enableVibration(true)
                    if (!k.badge) setShowBadge(false)
                },
            )
        }
    }

    /** Whether the user would see [k] now: app notifications on and the channel not blocked. */
    fun isOn(
        context: Context,
        k: NotifyKind,
    ): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        val ch = manager.getNotificationChannel(k.id) ?: return false
        return ch.importance != NotificationManager.IMPORTANCE_NONE
    }
}
