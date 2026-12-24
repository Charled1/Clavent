package dev.clavent.settings

import kotlinx.serialization.Serializable

/** Per-provider daily limits (0 = unlimited). Stored as settings JSON. */
@Serializable
data class ProviderBudget(val dailyTokens: Long = 0L, val dailyRequests: Int = 0) {
    fun limitedTokens(): Long? = dailyTokens.takeIf { it > 0L }

    fun limitedRequests(): Int? = dailyRequests.takeIf { it > 0 }

    fun over(
        tokensUsed: Long,
        requestsUsed: Int,
    ): Boolean {
        val tokenLimit = limitedTokens()
        val requestLimit = limitedRequests()
        return (tokenLimit != null && tokensUsed >= tokenLimit) ||
            (requestLimit != null && requestsUsed >= requestLimit)
    }

    companion object {
        val UNLIMITED = ProviderBudget()
    }
}
