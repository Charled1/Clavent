package dev.clavent.futures

import kotlinx.serialization.Serializable

/** An open or waiting real trade and what it still loses at its stop, costs included. */
@Serializable
data class OpenBet(
    val symbol: String,
    val side: Side,
    val risk: Double,
)

/**
 * Coins mostly move together, so three longs are closer to one trade three times as big than to three trades (ADR-0103).
 * The hourly moves of the last week say how much two coins share; where they are unknown, everything is taken as shared.
 */
object SameBet {
    private const val HOURS = 168

    /** The part of the open risk a new trade in [symbol] would repeat, in USDT. A trade against it takes nothing away. */
    fun shared(
        symbol: String,
        side: Side,
        bets: List<OpenBet>,
        together: Map<String, Double>,
    ): Double =
        bets.sumOf { bet ->
            val moves = if (bet.symbol.equals(symbol, ignoreCase = true)) 1.0 else together[bet.symbol.uppercase()] ?: if (bet.side == side) 1.0 else 0.0
            (if (bet.side == side) moves else -moves).coerceIn(0.0, 1.0) * bet.risk
        }

    /** How [symbol] moved with each of [others], from -1 to 1; a coin whose candles cannot be read is left out. */
    fun together(
        client: BinanceFutures,
        symbol: String,
        others: Collection<String>,
    ): Map<String, Double> {
        val wanted = others.map { it.uppercase() }.distinct().filter { it != symbol.uppercase() }
        if (wanted.isEmpty()) return emptyMap()
        val mine = bars(client, symbol.uppercase()) ?: return emptyMap()
        return wanted.mapNotNull { other ->
            val theirs = bars(client, other) ?: return@mapNotNull null
            StrategyDiagnostics.links(listOf(mine, theirs), 0L, Long.MAX_VALUE).firstOrNull()?.let { other to it.correlation }
        }.toMap()
    }

    /** The last week of [symbols] and Bitcoin, for a look at all of them at once. */
    fun moves(
        client: BinanceFutures,
        symbols: Collection<String>,
    ): Moves = Moves.of((symbols.map { it.uppercase() } + Moves.BITCOIN).distinct().mapNotNull { bars(client, it) })

    private fun bars(
        client: BinanceFutures,
        symbol: String,
    ): Bars? =
        try {
            Bars(symbol, client.klines(symbol, Timeframe.H1, HOURS), Timeframe.H1)
        } catch (_: BinanceError) {
            null
        }
}
