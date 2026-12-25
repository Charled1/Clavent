package dev.clavent.health

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS

/**
 * A reading past the user's own limit (ADR-0045). The lock screen shows only "Sağlık uyarısı"; the value appears once
 * the phone is unlocked. One notification per metric, replaced by the next. Never logs the value.
 */
class HealthAlertNotifier(
    private val context: Context,
) {
    fun post(
        m: Measurement,
        side: Int,
    ) {
        val name = context.getString(HEALTH_METRIC_LABELS.getValue(m.metric))
        val title = context.getString(if (side > 0) R.string.health_alert_above else R.string.health_alert_below, name)
        show(LIMIT_ID + m.metric.ordinal, MedNotifier.CHANNEL, title, value(m), NotificationCompat.PRIORITY_DEFAULT)
    }

    /** The fixed sentence for a dangerous reading (ADR-0113), in a channel of its own; the next one replaces it. */
    fun danger(
        m: Measurement,
        stage: DangerStage,
    ) {
        val side = Danger.side(m.metric, m.reading) ?: return
        val title = context.getString(R.string.health_danger_read, value(m)) + " " + context.getString(DangerWords.title(m.metric, side, stage))
        show(DANGER_ID + m.metric.ordinal, DANGER_CHANNEL, title, context.getString(DangerWords.signs(stage)), NotificationCompat.PRIORITY_MAX)
    }

    fun quiet(metric: HealthMetric) {
        context.getSystemService(NotificationManager::class.java)?.cancel(DANGER_ID + metric.ordinal)
    }

    private fun value(m: Measurement) = HealthFormat.value(m.metric, m.reading) + if (m.metric.unit.isEmpty()) "" else " ${m.metric.unit}"

    private fun show(
        id: Int,
        channel: String,
        title: String,
        text: String,
        priority: Int,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val open =
            PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val public =
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.health_alert_public))
                .build()
        manager.notify(
            id,
            NotificationCompat.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(title + "\n" + text))
                .setPriority(priority)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        const val DANGER_CHANNEL = "health_danger"
        private const val LIMIT_ID = 0x48A1
        private const val DANGER_ID = 0x48C1
    }
}
