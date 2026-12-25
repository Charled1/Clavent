package dev.clavent.health

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.ui.nav.Destination
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * ADR-0045 slice 2: the dose reminders. One notification per open dose with Aldım / 30 dk / Atla; the lock screen shows
 * only "İlaç zamanı" (user decision). One exact alarm wakes [MedReminderReceiver] at [MedReminders.nextWake]. Never logs
 * a medicine name or dose.
 */
class MedNotifier(
    private val context: Context,
    private val book: HealthBook,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun snoozes(): Map<DoseKey, Long> =
        prefs.all.mapNotNull { (k, v) ->
            val parts = k.removePrefix(SNOOZE).split(':')
            if (!k.startsWith(SNOOZE) || parts.size != 2) return@mapNotNull null
            val key = DoseKey(parts[0].toLongOrNull() ?: return@mapNotNull null, parts[1].toLongOrNull() ?: return@mapNotNull null)
            key to ((v as? Long) ?: return@mapNotNull null)
        }.toMap()

    private fun saveSnoozes(all: Map<DoseKey, Long>) {
        prefs.edit().apply {
            prefs.all.keys.filter { it.startsWith(SNOOZE) }.forEach { remove(it) }
            all.forEach { (k, until) -> putLong("$SNOOZE${k.medId}:${k.dueAt}", until) }
        }.apply()
    }

    suspend fun answer(
        key: DoseKey,
        status: DoseStatus,
    ) {
        book.logDose(DoseLog(medId = key.medId, dueAt = key.dueAt, status = status, at = clock()))
        refresh()
    }

    suspend fun snooze(key: DoseKey) {
        saveSnoozes(snoozes() + (key to clock() + MedSchedule.SNOOZE_MS))
        refresh()
    }

    /** Shows the open doses, clears the rest and sets the next alarm. Safe to call any time. */
    suspend fun refresh() {
        try {
            val now = clock()
            val z = zone()
            val meds = book.meds()
            val logs = book.doses(now - MedSchedule.MISSED_AFTER_MS - DAY_MS, now + DAY_MS)
            val snoozed = MedReminders.prune(snoozes(), now).also(::saveSnoozes)
            val open = MedReminders.showing(meds, logs, snoozed, now, z)
            val manager = context.getSystemService(NotificationManager::class.java)
            val shown = prefs.getStringSet(SHOWN, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
            val ids = open.map { it.notificationId() }.toSet()
            (shown - ids).forEach { manager?.cancel(it) }
            open.forEach { key -> meds.firstOrNull { it.id == key.medId }?.let { post(it, key, z) } }
            prefs.edit().putStringSet(SHOWN, ids.map { it.toString() }.toSet()).apply()
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val wake = MedReminders.nextWake(meds, logs, snoozed, now, z)
            if (wake == null) alarm.cancel(wakeIntent()) else alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, wakeIntent())
        } catch (e: Exception) {
            DiagLog.error(TAG, "reminder refresh failed", e)
        }
    }

    private fun post(
        med: Med,
        key: DoseKey,
        z: ZoneId,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val id = key.notificationId()
        val open =
            PendingIntent.getActivity(
                context,
                id,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val time = HM.format(Instant.ofEpochMilli(key.dueAt).atZone(z))
        val public =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.health_med_notify_public))
                .build()
        manager.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.health_med_notify_title, med.name, med.dose))
                .setContentText(context.getString(R.string.health_med_notify_text, time))
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setWhen(key.dueAt)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.health_med_taken), action(MedReminderReceiver.ACTION_TAKEN, key))
                .addAction(0, context.getString(R.string.health_med_snooze), action(MedReminderReceiver.ACTION_SNOOZE, key))
                .addAction(0, context.getString(R.string.health_med_skip), action(MedReminderReceiver.ACTION_SKIP, key))
                .build(),
        )
    }

    private fun action(
        what: String,
        key: DoseKey,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            (what.hashCode() * 31) xor key.notificationId(),
            Intent(context, MedReminderReceiver::class.java)
                .setAction(what)
                .putExtra(MedReminderReceiver.EXTRA_MED, key.medId)
                .putExtra(MedReminderReceiver.EXTRA_DUE, key.dueAt),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun wakeIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            WAKE_ID,
            Intent(context, MedReminderReceiver::class.java).setAction(MedReminderReceiver.ACTION_WAKE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val CHANNEL = "health"
        private const val TAG = "health-remind"
        private const val PREFS = "health_reminders"
        private const val SNOOZE = "snooze:"
        private const val SHOWN = "shown"
        private const val WAKE_ID = 0x4D45
        private const val DAY_MS = 86_400_000L
        private val HM = DateTimeFormatter.ofPattern("HH:mm")
    }
}
