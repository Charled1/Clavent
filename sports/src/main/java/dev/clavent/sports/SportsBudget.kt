package dev.clavent.sports

import dev.clavent.apivault.UsageSnapshot

/**
 * A source that can say how much of its daily request budget is left (the vault's counters,
 * ADR-0067). The hub asks it before live polling; sources without a cap return null usage.
 */
interface BudgetedSportsSource {
    fun usageFor(league: League): UsageSnapshot?
}

/**
 * Live-poll pacing against a source's remaining daily budget. The screen refreshes live games
 * and the goal notifier polls them; both read through the one hub cache, so they share this
 * budget and one fetch serves both. Free tiers (live-football-api: 20/day) must not be spent
 * in half an hour of one match.
 */
object SportsBudget {
    /** Requests automatic polling never spends; the refresh button may. */
    const val MANUAL_RESERVE = 2

    /** Never poll live data faster than the old fixed cadence. */
    const val MIN_INTERVAL_MS = 60_000L

    /** Assumed match length from kickoff (90 minutes, half time, stoppage, extra time). */
    const val MATCH_MS = 150 * 60_000L

    /** How often the watcher re-checks while automatic polling is paused for budget. */
    const val PAUSED_RECHECK_MS = 30 * 60_000L

    /** Requests left today: the smaller of the daily cap remainder and the provider credits. */
    fun remainingRequests(usage: UsageSnapshot?): Int? {
        if (usage == null) return null
        val byLimit = usage.dailyLimit?.let { (it - usage.dailyCount).coerceAtLeast(0) }
        val byCredits = usage.creditsRemaining?.coerceAtLeast(0)
        return when {
            byLimit == null -> byCredits
            byCredits == null -> byLimit
            else -> minOf(byLimit, byCredits)
        }
    }

    /** True when automatic polling must stop: the budget is known and only the reserve is left. */
    fun paused(remaining: Int?): Boolean = remaining != null && remaining <= MANUAL_RESERVE

    /**
     * The next live-poll interval, or null when automatic polling pauses (cache only).
     * No known cap keeps [defaultMs] (today's cadence). Otherwise the usable requests (left
     * minus the manual reserve) are spread over [msUntilHorizon] — the rest of the match,
     * capped at the end of the day — never faster than [MIN_INTERVAL_MS].
     */
    fun liveIntervalMs(
        remaining: Int?,
        msUntilHorizon: Long,
        defaultMs: Long,
    ): Long? {
        val usable = remaining?.minus(MANUAL_RESERVE)
        return when {
            remaining == null -> defaultMs
            paused(remaining) -> null
            msUntilHorizon <= 0L -> defaultMs
            else -> (msUntilHorizon / usable!!).coerceAtLeast(MIN_INTERVAL_MS)
        }
    }
}
