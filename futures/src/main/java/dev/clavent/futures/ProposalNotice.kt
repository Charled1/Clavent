package dev.clavent.futures

/** When a proposal that passed the gate tells the user: once at the start, once five minutes before it expires. */
object ProposalNotice {
    private const val REMIND_BEFORE_MS = 5 * 60_000L

    /** A scan always alerts; a proposal asked for in chat only while the app is not on screen. */
    fun alerts(
        proposal: Proposal,
        appVisible: Boolean,
    ): Boolean = proposal.status == ProposalStatus.OPEN && (proposal.source == Source.SCAN || !appVisible)

    fun remindAt(proposal: Proposal): Long = proposal.expiresAt - REMIND_BEFORE_MS

    fun reminds(
        proposal: Proposal?,
        now: Long,
    ): Boolean = proposal != null && proposal.status == ProposalStatus.OPEN && now < proposal.expiresAt
}
