package dev.clavent.automation

import dev.clavent.tools.notify.NotificationEntry

/** B6 event kinds (report B.3): device edges Clavent already observes; no new listener or permission. */
object EventKinds {
    const val NOTIFICATION = "notification"
    const val APP_FOREGROUND = "app_foreground"
    const val CHARGING = "charging"
    const val SCREEN_ON = "screen_on"
    const val SCREEN_OFF = "screen_off"
    const val NETWORK = "network"

    val ALL: Set<String> =
        setOf(NOTIFICATION, APP_FOREGROUND, CHARGING, SCREEN_ON, SCREEN_OFF, NETWORK)
}

/**
 * One device edge (B6): the kind plus, for notifications and foreground changes, the package and (for
 * notifications) the title/text used for matching. [postTime] stamps the edge so a replayed posting
 * cannot run a task twice.
 */
data class DeviceEvent(
    val kind: String,
    val packageName: String? = null,
    val title: String? = null,
    val text: String? = null,
    val key: String? = null,
    val postTime: Long = 0,
)

/** A posted notification as a [DeviceEvent] (the B6 notification kind rides the existing feed). */
fun NotificationEntry.toDeviceEvent(): DeviceEvent =
    DeviceEvent(
        kind = EventKinds.NOTIFICATION,
        packageName = packageName,
        title = title,
        text = text,
        key = key,
        postTime = postTime,
    )

/**
 * B6 pure matching: an `event` trigger matches the edges of its kind; notification edges also honour the
 * trigger's package/contains filters, foreground edges its package, and the remaining kinds match by
 * kind alone. The budget gate still applies afterwards (agent tasks only, [WakePolicy]).
 */
object EventMatcher {
    fun matches(
        trigger: Trigger,
        event: DeviceEvent,
    ): Boolean {
        if (trigger.type != "event" || trigger.eventKind != event.kind) return false
        return when (event.kind) {
            EventKinds.NOTIFICATION -> notificationMatches(trigger, event)
            EventKinds.APP_FOREGROUND ->
                trigger.packageName.isNullOrBlank() || trigger.packageName == event.packageName
            else -> event.kind in EventKinds.ALL
        }
    }

    /** The queue/dedup key for one posting of [event] under [trigger]; identical replays share it. */
    fun triggerKey(
        trigger: Trigger,
        event: DeviceEvent,
    ): String = "event:${trigger.eventKind}:${event.key.orEmpty()}:${event.postTime}"

    fun isValidKind(kind: String?): Boolean = kind != null && kind in EventKinds.ALL

    private fun notificationMatches(
        trigger: Trigger,
        event: DeviceEvent,
    ): Boolean {
        val contains = trigger.contains
        val pkgOk = trigger.packageName.isNullOrBlank() || trigger.packageName == event.packageName
        val haystack = "${event.title.orEmpty()} ${event.text.orEmpty()}"
        val textOk = contains.isNullOrBlank() || haystack.contains(contains, ignoreCase = true)
        return pkgOk && textOk
    }
}
