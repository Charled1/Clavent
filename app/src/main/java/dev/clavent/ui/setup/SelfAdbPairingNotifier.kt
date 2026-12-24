package dev.clavent.ui.setup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import dev.clavent.R
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.selfadb.SelfAdbPairingReceiver

/**
 * The pairing-code entry point (ADR-0063 decision 4): a notification whose RemoteInput action submits the
 * 6-digit code to [SelfAdbPairingReceiver] while the system pairing dialog is still open behind the shade.
 */
object SelfAdbPairingNotifier {
    private const val CHANNEL_ID = "self_adb_pairing"
    private const val REQUEST_CODE = 4712

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        // Without the notification runtime permission (API 33+) the post would silently vanish and the
        // user would type a code into nothing; refuse to open a pairing entry we cannot show. Opening
        // the entry is what puts the link into PAIRING; submissions outside it are ignored.
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (manager != null && granted && SelfAdbLink.beginPairingCodeEntry()) {
            val channelName = context.getString(R.string.setup_selfadb_channel)
            val importance = NotificationManager.IMPORTANCE_HIGH
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, channelName, importance))
            val intent =
                Intent(context, SelfAdbPairingReceiver::class.java).setAction(SelfAdbPairingReceiver.ACTION_SUBMIT_CODE)
            // Mutable: the system writes the typed RemoteInput result into this intent. One-shot, so the
            // same pending intent can never submit a second code.
            val pending =
                PendingIntent.getBroadcast(
                    context,
                    REQUEST_CODE,
                    intent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT,
                )
            val input =
                RemoteInput.Builder(SelfAdbPairingReceiver.KEY_CODE)
                    .setLabel(context.getString(R.string.setup_selfadb_notif_label))
                    .build()
            val action =
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_clavent,
                    context.getString(R.string.setup_selfadb_notif_action),
                    pending,
                ).addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .build()
            val notifText = context.getString(R.string.setup_selfadb_notif_text)
            val notification =
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_clavent)
                    .setContentTitle(context.getString(R.string.setup_selfadb_notif_title))
                    .setContentText(notifText)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(notifText))
                    .setOngoing(true)
                    .addAction(action)
                    .build()
            manager.notify(SelfAdbPairingReceiver.NOTIFICATION_ID, notification)
        }
    }
}
