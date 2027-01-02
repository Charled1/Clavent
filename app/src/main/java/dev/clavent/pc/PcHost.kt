package dev.clavent.pc

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog

/** The paired computer inside the app: its desk, the app trials, and the look in the background. */
class PcHost(private val app: ClaventApp) {
    val desk = PcDesk(app.secrets, Build.MODEL.orEmpty().ifBlank { "Android" })
    val apps = PcApps(app, desk, app.approvals)
    private val watch = PcWatch()

    /** The page is in sight, so what is new there needs no notification. */
    @Volatile var shown = false

    val active: Boolean get() = desk.paired

    suspend fun beat() {
        if (!shown) desk.look()
        val s = desk.state.value
        val news = s.view?.takeUnless { s.away }?.let(watch::see) ?: return
        if (shown) return
        if (news.asks > 0) post(ASKS, app.getString(R.string.pc_news_ask))
        news.done.lastOrNull()?.let { post(DONE, app.getString(R.string.pc_news_done)) }
    }

    /** Only that there is something; what it is stays behind the lock. */
    private fun post(
        id: Int,
        words: String,
    ) {
        val open =
            PendingIntent.getActivity(
                app,
                ASKS,
                Intent(app, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse("clavent://open/pc")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val note =
            NotificationCompat.Builder(app, "tasks")
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(app.getString(R.string.pc_title))
                .setContentText(words)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        runCatching { app.getSystemService(NotificationManager::class.java).notify("pc", id, note) }.onFailure { DiagLog.error("pc", "notify", it) }
    }

    private companion object {
        const val ASKS = 1491
        const val DONE = 1492
    }
}
