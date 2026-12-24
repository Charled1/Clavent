package dev.clavent.policy

/**
 * The money-moving tools: the only calls full approval (user ruling 2026-12-13) still cards.
 * Explicit by design — an unknown tool is not money, so a new payment tool must be added here
 * to keep its card in full approval. The futures propose tools file the card the user confirms
 * (with biometrics) before a real order is sent, unless the user leaves open positions to the agent
 * (ADR-0088); paper and read tools move no real money, and the budget/deposit/portfolio tools only
 * write the local ledger.
 */
object MoneyActions {
    /** Normalized tool names that spend or transfer money (see the class note for the futures pair). */
    val TOOLS =
        setOf(
            "futures_action_propose",
            "futures_order",
            "futures_order_cancel",
            "futures_order_close",
            "futures_order_modify",
            "futures_order_place",
            "futures_propose",
            "futures_stop_propose",
            "spot_order",
            "spot_order_place",
            // Reserved generic payment names: no registered tool carries them today.
            "checkout",
            "money_transfer",
            "pay",
            "payment",
            "purchase",
            "transfer",
        )

    /** True when [tool] (bare, `mcp__phone__…` or `dsh_…`) is a money-moving action. */
    fun isMoney(tool: String): Boolean = tool.substringAfterLast("__").lowercase().removePrefix("dsh_") in TOOLS
}
