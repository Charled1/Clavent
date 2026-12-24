package dev.clavent.tools.notify

/**
 * The narrow app-side host [PhoneNotificationListener] needs (G2/A1): the app registers itself
 * at startup, and the listener in :tools reaches app services only through this.
 */
interface NotificationHost {
    fun recordNotification(entry: NotificationEntry)

    fun learnFromNotification(
        pkg: String,
        media: Boolean,
        message: Boolean,
        text: String,
    )
}

/** The one registered host (process-wide, like TaskCalls.shared). */
object NotificationHosts {
    @Volatile var current: NotificationHost? = null
}
