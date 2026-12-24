package dev.clavent.futures

// Public since the :futures extraction (G2/A1): FuturesScreen binds confirms through it.
object ActionBinding {
    fun proposal(proposal: Proposal): String =
        listOf(
            "proposal",
            proposal.id,
            proposal.symbol,
            proposal.side.name,
            proposal.entry.toString(),
            proposal.gate.sizing?.qty.toString(),
            proposal.gate.sizing?.notional.toString(),
            proposal.stop.toString(),
            proposal.tp.toString(),
            proposal.waitMinutes.toString(),
            proposal.invalidation.toString(),
            proposal.management.toString(),
        ).joinToString(":")

    fun stop(
        cardId: String,
        positionId: String,
        newStop: Double,
    ): String = "stop:$cardId:$positionId:$newStop"

    fun partial(
        cardId: String,
        positionId: String,
        fraction: Double,
    ): String = "partial:$cardId:$positionId:$fraction"

    fun close(positionId: String): String = "close:$positionId"

    fun takeProfit(
        cardId: String,
        positionId: String,
        price: Double,
    ): String = "tp:$cardId:$positionId:$price"
}
