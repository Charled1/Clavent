package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.NoteRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TargetRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime

class RoomInvestRepo(
    private val db: () -> BudgetDatabase,
    private val places: FundPlaces = MemoryFundPlaces(),
    /** The fund the budget counts, and whatever may change it. */
    private val pocket: () -> String? = { null },
    private val pocketChanges: () -> Flow<*> = { emptyFlow<Unit>() },
) : InvestRepo {
    constructor(db: BudgetDatabase) : this({ db })

    override fun cashFunds() = CashFunds(runCatching(pocket).getOrNull(), places.state.value)

    override fun placeFund(
        symbol: String,
        invested: Boolean?,
    ) = places.put(symbol, invested)

    override fun rename(
        assetId: Long,
        name: String,
    ) = dao.rename(assetId, name)

    private val dao get() = db().investDao()

    override fun view(
        today: LocalDate,
        now: LocalDateTime,
    ): PortfolioView {
        // Read before the transaction: the budget's own file is not the database's business.
        val cash = cashFunds()
        return db().runInTransaction<PortfolioView> {
            PortfolioView.build(
                dao.assets(),
                dao.trades(),
                dao.deposits(),
                dao.latestPrices(),
                dao.targets(),
                dao.notes(),
                dao.investEntries(),
                today,
                now,
                cash,
            )
        }
    }

    override fun observe(): Flow<Unit> = merge(stored(), places.state.drop(1).map { }, pocketChanges().map { cashFunds().pocket }.distinctUntilChanged().drop(1).map { })

    private fun stored(): Flow<Unit> =
        combine(
            dao.observeAssets(),
            dao.observeTrades(),
            dao.observeDeposits(),
            dao.observePriceCount(),
            dao.observeTargets(),
            dao.observeNotes(),
            dao.observeInvestEntries(),
        ) { _ -> }

    override fun addTrade(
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
    ): WriteResult =
        db().runInTransaction<WriteResult> {
            val sym = symbol.trim().uppercase()
            if (sym.isEmpty() || quantity.signum() <= 0 || price.signum() < 0 || fee.signum() < 0 || cls == AssetClass.DEPOSIT) {
                return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            }
            // USDTRY is the hidden rate asset: a trade would un-archive it and report it as a holding.
            if (cls == AssetClass.COMMODITY && sym == PortfolioView.USDTRY) return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            // entry_id must name an existing budget "YatÄ±rÄ±m" record.
            if (!validBudgetLink(source, side, entryId)) return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            if (entryId != null && dao.investEntryCount(entryId) == 0) return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            if (entryId != null && dao.tradeForEntry(entryId) != null) return@runInTransaction WriteResult.Rejected(Reason.ENTRY_USED)
            var asset = dao.assetBy(cls, sym)
            if (side == TradeSide.SELL) {
                if (asset == null) return@runInTransaction WriteResult.Rejected(Reason.UNKNOWN_ASSET)
                if (!InvestMath.canSell(dao.tradesFor(asset.id), quantity, date)) {
                    return@runInTransaction WriteResult.Rejected(Reason.OVERSELL)
                }
            }
            if (asset == null) {
                val currency = currencyForNewAsset(cls, sym)
                val id = dao.insertAsset(AssetRow(cls = cls, symbol = sym, name = name?.trim()?.ifEmpty { null } ?: sym, currency = currency))
                asset = dao.asset(id)!!
            } else if (asset.archived) {
                dao.setArchived(asset.id, false)
            }
            val id =
                dao.insertTrade(
                    TradeRow(
                        assetId = asset.id,
                        side = side,
                        quantity = quantity,
                        price = price,
                        fee = fee,
                        currency = asset.currency,
                        date = date,
                        source = source,
                        entryId = entryId,
                    ),
                )
            // Selling everything archives the asset: it stops being priced, reported and sent to the web fallback. A later
            // buy un-archives it (above).
            if (side == TradeSide.SELL && InvestMath.holding(dao.tradesFor(asset.id), date.year).quantity.signum() == 0) {
                dao.setArchived(asset.id, true)
            }
            WriteResult.Ok(id)
        }

    override fun setTarget(
        cls: AssetClass,
        percent: Int?,
    ): WriteResult {
        if (percent == null) {
            dao.deleteTarget(cls)
            return WriteResult.Ok(0)
        }
        if (percent !in 0..100) return WriteResult.Rejected(Reason.BAD_INPUT)
        dao.upsertTarget(TargetRow(cls, percent))
        return WriteResult.Ok(0)
    }

    override fun addDeposit(
        bank: String,
        principal: BigDecimal,
        annualRate: BigDecimal,
        start: LocalDate,
        end: LocalDate,
        net: Boolean,
    ): WriteResult =
        db().runInTransaction<WriteResult> {
            if (!end.isAfter(start) || principal.signum() <= 0 || annualRate.signum() < 0 || bank.isBlank()) {
                return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            }
            val n = dao.assets().count { it.cls == AssetClass.DEPOSIT } + 1
            val id = dao.insertAsset(AssetRow(cls = AssetClass.DEPOSIT, symbol = "DEP-$n", name = bank.trim(), currency = Money.code))
            dao.upsertDeposit(DepositRow(id, principal, annualRate, start, end, bank.trim(), net))
            WriteResult.Ok(id)
        }

    override fun closeDeposit(
        assetId: Long,
        renewedEnd: LocalDate?,
        renewedRate: BigDecimal?,
    ): WriteResult =
        db().runInTransaction<WriteResult> {
            val d = dao.deposits().firstOrNull { it.assetId == assetId } ?: return@runInTransaction WriteResult.Rejected(Reason.UNKNOWN_ASSET)
            if (renewedEnd != null) {
                if (!renewedEnd.isAfter(d.end)) return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
                dao.upsertDeposit(d.copy(principal = InvestMath.depositMaturity(d), start = d.end, end = renewedEnd, annualRate = renewedRate ?: d.annualRate))
            } else {
                dao.upsertDeposit(d.copy(closed = true))
                dao.setArchived(assetId, true)
            }
            WriteResult.Ok(assetId)
        }

    override fun recordPrice(
        assetId: Long,
        price: BigDecimal,
        currency: String,
        source: String,
        origin: PriceOrigin,
        at: LocalDateTime,
    ): WriteResult {
        if (price.signum() <= 0) return WriteResult.Rejected(Reason.BAD_INPUT)
        if (origin == PriceOrigin.AGENT_WEB) {
            // Brake against a wrong page (spec "Fiyatlar"): at most one agent price per asset a day, and never more than 20%
            // away from the last feed price; measured against the feed, so agent writes cannot ratchet the price.
            if (dao.agentPricesSince(assetId, at.toLocalDate().atStartOfDay()) > 0) return WriteResult.Rejected(Reason.PRICE_JUMP)
            val last = dao.latestFeedFor(assetId) ?: latest(assetId)
            if (last != null && price.divide(last.price, MathContext.DECIMAL64).subtract(BigDecimal.ONE).abs() > BRAKE) {
                return WriteResult.Rejected(Reason.PRICE_JUMP)
            }
        }
        return WriteResult.Ok(dao.insertPrice(PriceRow(assetId = assetId, at = at, price = price, currency = currency, source = source, origin = origin)))
    }

    override fun addNote(
        scope: String,
        text: String,
        at: LocalDateTime,
    ): Long = dao.insertNote(NoteRow(at = at, scope = scope, text = text))

    override fun hideNote(
        id: Long,
        today: LocalDate,
    ) = dao.hideNote(id, today)

    override fun compactPrices(now: LocalDateTime) = db().runInTransaction { dao.compactPricesBefore(now.minusYears(1)) }

    override fun assets(): List<AssetRow> = dao.assets()

    override fun latest(assetId: Long): PriceRow? = dao.latestFor(assetId)

    override fun trades(assetId: Long): List<TradeRow> = dao.tradesFor(assetId)

    override fun allTrades(): List<TradeRow> = dao.trades()

    override fun deposits(): List<DepositRow> = dao.deposits()

    override fun removeTrade(id: Long): WriteResult = replaceTrade(id) { null }

    override fun editTrade(
        id: Long,
        quantity: BigDecimal?,
        price: BigDecimal?,
        fee: BigDecimal?,
        date: LocalDate?,
    ): WriteResult =
        replaceTrade(id) { t ->
            t.copy(quantity = quantity ?: t.quantity, price = price ?: t.price, fee = fee ?: t.fee, date = date ?: t.date)
        }

    /** Swaps trade [id] for [change] (null = delete) if the asset's history stays consistent, then re-derives archived. */
    private fun replaceTrade(
        id: Long,
        change: (TradeRow) -> TradeRow?,
    ): WriteResult =
        db().runInTransaction<WriteResult> {
            val old = dao.trade(id) ?: return@runInTransaction WriteResult.Rejected(Reason.UNKNOWN_ASSET)
            val new = change(old)
            if (new != null && (new.quantity.signum() <= 0 || new.price.signum() < 0 || new.fee.signum() < 0)) {
                return@runInTransaction WriteResult.Rejected(Reason.BAD_INPUT)
            }
            val after = dao.tradesFor(old.assetId).filter { it.id != id } + listOfNotNull(new)
            if (!InvestMath.consistent(after)) return@runInTransaction WriteResult.Rejected(Reason.OVERSELL)
            if (new == null) dao.deleteTrade(id) else dao.updateTrade(new)
            dao.setArchived(old.assetId, InvestMath.holding(after, LocalDate.now().year).quantity.signum() == 0)
            WriteResult.Ok(id)
        }

    override fun history(
        assetId: Long,
        days: Int,
        now: LocalDateTime,
    ): List<PriceRow> = dao.pricesFor(assetId, now.minusDays(days.toLong()))

    override fun ensureAsset(
        cls: AssetClass,
        symbol: String,
        currency: String,
        archived: Boolean,
    ): AssetRow =
        db().runInTransaction<AssetRow> {
            dao.assetBy(cls, symbol) ?: dao.asset(dao.insertAsset(AssetRow(cls = cls, symbol = symbol, name = symbol, currency = currency, archived = archived)))!!
        }

    private companion object {
        val BRAKE = BigDecimal("0.20")
    }
}
