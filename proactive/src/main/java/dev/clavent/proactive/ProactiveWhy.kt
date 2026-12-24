package dev.clavent.proactive

/** One fact about why a card appeared; built only from fields the card itself carries. */
enum class WhyFact {
    LOCAL_DETECTOR,
    SCHEDULED_TASK,
    NOTIFIED,
    FEED_ONLY,
    CREATED,
}

/** [createdAtMs] is the card's creation time; every line carries it so the sheet needs no second source. */
data class WhyLine(
    val fact: WhyFact,
    val createdAtMs: Long,
)

/**
 * The explanation lines for a card: where it came from, how it was delivered and when it appeared.
 * A dropped card was never stored, so it carries no delivery line.
 */
object ProactiveWhy {
    fun lines(card: ProactiveCard): List<WhyLine> {
        val source = if (card.source == CardSource.TASK) WhyFact.SCHEDULED_TASK else WhyFact.LOCAL_DETECTOR
        val delivery =
            when (card.route) {
                Route.NOTIFY -> WhyFact.NOTIFIED
                Route.FEED -> WhyFact.FEED_ONLY
                Route.DROP -> null
            }
        return listOfNotNull(
            WhyLine(source, card.createdAt),
            delivery?.let { WhyLine(it, card.createdAt) },
            WhyLine(WhyFact.CREATED, card.createdAt),
        )
    }
}
