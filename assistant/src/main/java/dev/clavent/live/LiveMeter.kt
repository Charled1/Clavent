package dev.clavent.live

/** Time and money of one session over all its links. Only time with an open link counts, because only that is paid. */
internal class LiveMeter(private val rates: LiveRates) {
    private var closedMs = 0L
    private var closedCost = 0L
    private var openedAt: Long? = null
    private var usage = LiveUsage()

    fun open(now: Long) {
        openedAt = now
        usage = LiveUsage()
    }

    fun report(total: LiveUsage) {
        if (openedAt != null) usage = total
    }

    fun close(now: Long) {
        closedCost += linkCost(now)
        closedMs += linkMs(now)
        openedAt = null
        usage = LiveUsage()
    }

    fun activeMs(now: Long): Long = closedMs + linkMs(now)

    /** Null when no price is set: an unknown price is not a free one. */
    fun cost(now: Long): Long? = if (rates == LiveRates()) null else closedCost + linkCost(now)

    private fun linkMs(now: Long): Long = openedAt?.let { (now - it).coerceAtLeast(0) } ?: 0

    /** Our own clock counts when the service reports less, so a silent service cannot run past the cap. */
    private fun linkCost(now: Long): Long {
        val ms = maxOf(linkMs(now), usage.seconds * MS)
        val tokens =
            usage.textIn * rates.textIn + usage.audioIn * rates.audioIn + usage.cachedIn * rates.cachedIn +
                usage.textOut * rates.textOut + usage.audioOut * rates.audioOut
        return ms * rates.perMinute / MINUTE_MS + tokens / MILLION
    }

    private companion object {
        const val MS = 1_000L
        const val MINUTE_MS = 60_000L
        const val MILLION = 1_000_000L
    }
}
