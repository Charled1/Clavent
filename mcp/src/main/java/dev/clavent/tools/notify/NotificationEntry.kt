package dev.clavent.tools.notify

/** One posted notification as the phone tools see it (extracted from NotificationStore.kt, G2/A1). */
data class NotificationEntry(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postTime: Long,
    val replyable: Boolean = false,
)
