package dev.clavent.tools.notify

import android.app.Notification
import android.content.ComponentName
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PhoneNotificationListener : NotificationListenerService() {
    // Vault writes are file I/O; they never run on the listener's main thread.
    private val logScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        /** The bound instance, or null when the system has dropped us (checked by the KeepAlive watchdog, Y10). */
        @Volatile var instance: PhoneNotificationListener? = null
            private set
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onListenerConnected() {
        // Catch up on anything posted while we were disconnected. Right after access is granted the system can still
        // reject this call ("unknown notification listener"); new notifications arrive anyway.
        runCatching { activeNotifications?.forEach(::store) }
    }

    override fun onListenerDisconnected() {
        requestRebind(ComponentName(this, PhoneNotificationListener::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = store(sbn)

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        NotificationStore.shared.replyActions.remove(sbn.key)
        NotificationStore.shared.markRemoved(sbn.key)
    }

    private fun store(sbn: StatusBarNotification) {
        val n = sbn.notification
        // Orion t10: its own one-off notifications (reminder, price alert) are readable, but never start a task or reach
        // the memory log; its ongoing service notifications stay out.
        val own = sbn.packageName == packageName
        if (own && !OwnNotifications.keep(n.flags)) return
        // Group summaries repeat their children ("3 new messages").
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        if (!own) learnForAtlas(sbn.packageName, n)
        val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
        if (reply != null) NotificationStore.shared.replyActions[sbn.key] = reply
        NotificationEntry(
            key = sbn.key,
            packageName = sbn.packageName,
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty(),
            text =
                lastMessage(extras)
                    ?: (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
                        ?.toString().orEmpty(),
            postTime = sbn.postTime,
            replyable = reply != null,
        ).also { e ->
            // Updates of the same notification are not logged again.
            if (!NotificationStore.shared.add(e, emit = !own)) return@also
            if (own) return@also
            NotificationHosts.current?.let { host ->
                logScope.launch { runCatching { host.recordNotification(e) } }
            }
        }
    }

    /**
     * The app map learns from media and messaging notifications: the title playing, or who the chat is with. Called on
     * every update (a new track is an update of the same notification); only the title is passed on, never the text.
     */
    private fun learnForAtlas(
        pkg: String,
        n: Notification,
    ) {
        val extras = n.extras
        val media = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        val message = !media && (n.category == Notification.CATEGORY_MESSAGE || extras.containsKey(Notification.EXTRA_MESSAGES))
        if (!media && !message) return
        val title =
            (if (message) extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) else null)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE)
                ?: return
        val host = NotificationHosts.current ?: return
        val text = title.toString()
        logScope.launch { runCatching { host.learnFromNotification(pkg, media, message, text) } }
    }

    /** MessagingStyle notifications carry the conversation; the newest message is the useful part. */
    private fun lastMessage(extras: Bundle): String? {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return null
        val last = messages.lastOrNull() as? Bundle ?: return null
        val text = last.getCharSequence("text")?.toString() ?: return null
        val sender = last.getCharSequence("sender")?.toString()
        return if (sender != null) "$sender: $text" else text
    }
}
