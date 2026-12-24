package dev.clavent.futures

class ConfirmedTap private constructor(
    val proposalId: String,
    val at: Long,
    val actionKey: String? = null,
) {
    companion object {
        // Public since the :futures extraction (G2/A1): the confirm gate in :app mints these.
        fun fromBiometric(
            proposalId: String,
            at: Long,
            actionKey: String? = null,
        ): ConfirmedTap = ConfirmedTap(proposalId, at, actionKey)
    }
}
