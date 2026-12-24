package dev.clavent.assistant

/**
 * Which suggestions become a notification (spec: sparse). Only urgent on-device rule cards — a bill to pay, a missed
 * call — never Haiku's cards or time-of-day ones; at most [MAX_PER_DAY] a day, each at most once, none the user already
 * closed, and none while the empty chat is on screen (the card is right there).
 */
object NotifyPolicy {
    const val MAX_PER_DAY = 2
    private val URGENT = setOf(SuggestionKind.BILL, SuggestionKind.MISSED_CALL)

    fun pick(
        current: List<Suggestion>,
        sentToday: Set<String>,
        isDismissed: (String) -> Boolean,
        appShowing: Boolean,
        enabled: Boolean,
        seenToday: Set<String> = emptySet(),
    ): List<Suggestion.Rule> {
        if (!enabled || appShowing) return emptyList()
        val room = (MAX_PER_DAY - sentToday.size).coerceAtLeast(0)
        return current.filterIsInstance<Suggestion.Rule>()
            .filter { it.kind in URGENT && it.id !in sentToday && it.id !in seenToday && !isDismissed(it.id) }
            .take(room)
    }

    /** Urgent cards on screen right now: the user has seen them in the app, so they are never notified later. */
    fun seenNow(
        current: List<Suggestion>,
        appShowing: Boolean,
    ): Set<String> =
        if (!appShowing) emptySet() else current.filterIsInstance<Suggestion.Rule>().filter { it.kind in URGENT }.map { it.id }.toSet()

    /**
     * The notification's line: as generic as the widget's ("A bill notification arrived"). Many phones show full
     * notification content on the lock screen, so the amount and the caller stay in the app's card.
     */
    fun notificationLine(s: Suggestion.Rule): WidgetLine = widgetLine(s) { it }

    /** Only a notification that actually went out uses up the day's quota. */
    fun countsTowardQuota(
        sentOk: Boolean,
        notificationsEnabled: Boolean,
    ): Boolean = sentOk && notificationsEnabled
}
