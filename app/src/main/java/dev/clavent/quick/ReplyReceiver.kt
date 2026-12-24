package dev.clavent.quick

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.clavent.ClaventApp
import dev.clavent.R

/** Sends what the user typed into a reply notification's inline field to the open chat. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim().orEmpty()
        val app = context.applicationContext as ClaventApp
        val manager = context.getSystemService(NotificationManager::class.java)
        val id = intent.getIntExtra(EXTRA_ID, 0)
        if (text.isEmpty()) {
            manager.cancel(id)
            return
        }
        app.chat.send(text)
        // Replacing the notification is what stops the inline field's spinner; the next reply replaces this in turn.
        val sent =
            NotificationCompat.Builder(context, intent.getStringExtra(EXTRA_CHANNEL).orEmpty())
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.reply_title))
                .setContentText(context.getString(R.string.reply_sent, text.take(120)))
                .setOnlyAlertOnce(true)
                .setTimeoutAfter(15_000)
                .build()
        manager.notify(id, sent)
    }

    companion object {
        const val KEY_TEXT = "text"
        const val EXTRA_ID = "id"
        const val EXTRA_CHANNEL = "channel"
    }
}
