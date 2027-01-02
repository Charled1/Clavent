package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

sealed interface WriteResult {
    data class Ok(
        val id: Long,
    ) : WriteResult

    data class Rejected(
        val reason: Reason,
    ) : WriteResult
}

enum class Reason { OVERSELL, ENTRY_USED, UNKNOWN_ASSET, BAD_INPUT, PRICE_JUMP }

/** The portfolio store (spec "Veri modeli"): every write goes through these rules. */
interface InvestRepo {
    fun view(
        today: LocalDate = LocalDate.now(),
        now: LocalDateTime = LocalDateTime.now(),
    ): PortfolioView

    /** Emits whenever anything the portfolio view reads changes. */
    fun observe(): Flow<Unit>

    fun addTrade(
        cls: AssetClass,
        symbol: String,
        name: String?,
        side: TradeSide,
        quantity: BigDecimal,
        price: BigDecimal,
        fee: BigDecimal,
        date: LocalDate,
        source: TradeSource,
        entryId: Long?,
    ): WriteResult

    fun setTarget(
        cls: AssetClass,
        percent: Int?,
    ): WriteResult

    fun addDeposit(
        bank: String,
        principal: BigDecimal,
        annualRate: BigDecimal,
        start: LocalDate,
        end: LocalDate,
        net: Boolean,
    ): WriteResult

    fun closeDeposit(
        assetId: Long,
        renewedEnd: LocalDate?,
        renewedRate: BigDecimal?,
    ): WriteResult

    fun recordPrice(
        assetId: Long,
        price: BigDecimal,
        currency: String,
        source: String,
        origin: PriceOrigin,
        at: LocalDateTime,
    ): WriteResult

    fun addNote(
        scope: String,
        text: String,
        at: LocalDateTime,
    ): Long

    fun hideNote(
        id: Long,
        today: LocalDate,
    )

    fun compactPrices(now: LocalDateTime)

    fun assets(): List<AssetRow>

    /** Which funds are money at hand and not an investment. */
    fun cashFunds(): CashFunds = CashFunds()

    /** The user wants this fund shown as an investment (true), kept out (false), or left to its kind (null). */
    fun placeFund(
        symbol: String,
        invested: Boolean?,
    ) = Unit

    /** The fund's title as its source writes it. */
    fun rename(
        assetId: Long,
        name: String,
    ) = Unit

    fun latest(assetId: Long): PriceRow?

    /** Trades of one asset, newest first (asset screen). */
    fun trades(assetId: Long): List<TradeRow>

    /** Every trade, oldest first, with its id (portfolio_list). */
    fun allTrades(): List<TradeRow> = emptyList()

    /** Every deposit, closed ones included (deposit_list). */
    fun deposits(): List<DepositRow> = emptyList()

    /** Deletes a trade the user says was wrong; refused (OVERSELL) if a later sell would be left unbacked. */
    fun removeTrade(id: Long): WriteResult = WriteResult.Rejected(Reason.BAD_INPUT)

    /** Corrects a recorded trade; null fields stay. Refused the same way as [removeTrade]. */
    fun editTrade(
        id: Long,
        quantity: BigDecimal?,
        price: BigDecimal?,
        fee: BigDecimal?,
        date: LocalDate?,
    ): WriteResult = WriteResult.Rejected(Reason.BAD_INPUT)

    /** Recorded prices of the last [days] days, oldest first (chart, daily moves). */
    fun history(
        assetId: Long,
        days: Int,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<PriceRow>

    /** Creates the asset if missing (used by the price updater for the hidden USD/TRY rate). */
    fun ensureAsset(
        cls: AssetClass,
        symbol: String,
        currency: String,
        archived: Boolean,
    ): AssetRow
}

/** Symbols quoted in USD wherever they trade (ounce gold/silver, Yahoo GC=F/SI=F); everything else new is TRY. */
private val USD_QUOTED_SYMBOLS = setOf("XAU", "XAG")

/**
 * Currency a newly created asset's trades are recorded in (G1/O-12): crypto and the USD-quoted
 * ounce metals in USD, everything else in TRY. Saving XAU as TRY mixed its USD average cost into
 * TRY P/L, off by the exchange rate. Existing assets keep the currency they were created with.
 */
fun currencyForNewAsset(
    cls: AssetClass,
    symbol: String,
): String = if (cls == AssetClass.CRYPTO || symbol.trim().uppercase() in USD_QUOTED_SYMBOLS) "USD" else Money.code

/** A budget investment entry is an outflow. Linking a sale would consume the wrong record. */
fun validBudgetLink(
    source: TradeSource,
    side: TradeSide,
    entryId: Long?,
): Boolean = if (entryId == null) source != TradeSource.BUDGET else entryId > 0 && side == TradeSide.BUY
