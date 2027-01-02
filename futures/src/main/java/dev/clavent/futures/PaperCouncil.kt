package dev.clavent.futures

import java.io.File

/** Offline simulation only. Has no exchange client, credentials, or path to a live order. */
object PaperCouncil {
    enum class Check { CAPITAL, AUDIT, DAILY_LOSS, EXPOSURE, POSITIONS, PRICE, COST, PROTECTION, AUTHORITY }

    enum class Result { VOTES, RISK, STALE, LIMIT, APPROVAL, DUPLICATE, RECORDED }

    data class Idea(val id: String, val account: String, val symbol: String, val side: Side, val units: Long, val expires: Long)

    fun ballotBlock(votes: List<Ballot>): Result? =
        when {
            votes.singleOrNull { it.seat == Seat.RISK }?.yes != true -> Result.RISK
            votes.distinctBy { it.seat }.size != votes.size || !Council.passed(votes) -> Result.VOTES
            else -> null
        }

    /** The file itself is the simulated order. Exclusive creation fences retries after a restart. */
    fun simulate(
        directory: File,
        idea: Idea,
        approved: Idea?,
        votes: List<Ballot>,
        passed: Set<Check>,
        quoteExpires: Long,
        now: Long,
    ): Result {
        ballotBlock(votes)?.let { return it }
        if (now >= quoteExpires) return Result.STALE
        if (!passed.containsAll(Check.entries) || idea.units <= 0) return Result.LIMIT
        if (idea != approved || now >= idea.expires) return Result.APPROVAL
        if (idea.account.isBlank() || idea.symbol.isBlank() || !idea.id.matches(Regex("[a-z0-9_-]{1,64}"))) return Result.APPROVAL
        directory.mkdirs()
        val order = File(directory, "paper-${idea.id}")
        if (!order.createNewFile()) return Result.DUPLICATE
        order.writeText(idea.toString())
        return Result.RECORDED
    }
}
