package dev.clavent.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.LocalTime
import java.util.concurrent.TimeUnit

private const val CHANNEL = "updates"
private const val ID = 7126
private val START_DELAY_MS = TimeUnit.MINUTES.toMillis(2)
private val TICK_MS = TimeUnit.HOURS.toMillis(1)

/** One silent line that opens About; nothing is installed from the notification. */
internal fun notifyUpdate(
    context: Context,
    news: UpdateNews,
) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    manager.createNotificationChannel(
        NotificationChannel(CHANNEL, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_LOW),
    )
    val open =
        Intent(Intent.ACTION_VIEW, Uri.parse("clavent://open/about"), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val text = if (news.downloaded) R.string.update_news_ready else R.string.update_news_found
    val notification =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_clavent)
            .setContentTitle(context.getString(R.string.update_news_title, news.version.removePrefix("v")))
            .setContentText(context.getString(text))
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(context, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
    manager.notify(ID, notification)
}

internal fun updateMemory(settings: AppSettings): UpdateMemory =
    object : UpdateMemory {
        override val mode get() = settings.updateMode.value
        override var nextAt by settings::updateNextAt
        override var told by settings::updateTold
    }

internal fun createUpdateWatch(
    app: ClaventApp,
    controller: UpdateController,
): UpdateWatch =
    UpdateWatch(
        controller,
        updateMemory(app.settings),
        metered = { app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true },
        tell = { notifyUpdate(app, it) },
    )

/** Runs as long as the process lives. No alarm of its own: a new version can wait until the app is awake anyway. */
internal suspend fun watchUpdates(watch: UpdateWatch) {
    delay(START_DELAY_MS)
    while (true) {
        try {
            watch.look(System.currentTimeMillis(), LocalTime.now().hour)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            DiagLog.error("update", "watch", e)
        }
        delay(TICK_MS)
    }
}
