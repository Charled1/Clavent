package dev.clavent.quick

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.ui.nav.Destination

/** An answer that came while no screen of the app is in front, with a field to answer back. */
internal class ReplyNotifier(private val context: Context) {
    fun post(text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REPLIES, context.getString(R.string.channel_replies), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            PendingIntent.getActivity(
                context,
                1,
                Intent(
                    context,
                    MainActivity::class.java,
                ).putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val n =
            NotificationCompat.Builder(context, CHANNEL_REPLIES)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.reply_title))
                .setContentText(text.take(200))
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.take(3000)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .addAction(replyAction())
                .build()
        manager.notify(REPLY_ID, n)
    }

    /** "Yanıtla" with an inline text field, so a follow-up does not need the app opened. */
    private fun replyAction(): NotificationCompat.Action {
        val intent =
            Intent(context, ReplyReceiver::class.java)
                .putExtra(ReplyReceiver.EXTRA_ID, REPLY_ID)
                .putExtra(ReplyReceiver.EXTRA_CHANNEL, CHANNEL_REPLIES)
        // Mutable: the system writes the typed text into context intent.
        val pending = PendingIntent.getBroadcast(context, 2, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val input =
            RemoteInput.Builder(
                ReplyReceiver.KEY_TEXT,
            ).setLabel(context.getString(R.string.reply_hint)).build()
        return NotificationCompat.Action.Builder(R.drawable.ic_stat_clavent, context.getString(R.string.reply_action), pending)
            .addRemoteInput(input).setAllowGeneratedReplies(false).build()
    }

    private companion object {
        const val CHANNEL_REPLIES = "replies"
        const val REPLY_ID = 2
    }
}
