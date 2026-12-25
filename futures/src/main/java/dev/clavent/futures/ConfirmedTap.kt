package dev.clavent.futures

class ConfirmedTap private constructor(
    val proposalId: String,
    val at: Long,
    val actionKey: String? = null,
) {
    companion object {
        fun fromBiometric(
            proposalId: String,
            at: Long,
            actionKey: String? = null,
        ): ConfirmedTap = ConfirmedTap(proposalId, at, actionKey)
    }
}
