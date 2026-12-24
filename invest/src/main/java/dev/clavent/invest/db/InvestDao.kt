package dev.clavent.invest.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.AssetClass
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalDateTime

@Dao
interface InvestDao {
    @Query("SELECT * FROM asset ORDER BY id")
    fun assets(): List<AssetRow>

    @Query("SELECT * FROM asset ORDER BY id")
    fun observeAssets(): Flow<List<AssetRow>>

    @Query("SELECT * FROM asset WHERE cls = :cls AND symbol = :symbol")
    fun assetBy(
        cls: AssetClass,
        symbol: String,
    ): AssetRow?

    @Query("SELECT * FROM asset WHERE id = :id")
    fun asset(id: Long): AssetRow?

    @Insert fun insertAsset(a: AssetRow): Long

    @Query("UPDATE asset SET archived = :archived WHERE id = :id")
    fun setArchived(
        id: Long,
        archived: Boolean,
    )

    @Query("UPDATE asset SET name = :name WHERE id = :id")
    fun rename(
        id: Long,
        name: String,
    )

    @Query("SELECT * FROM trade ORDER BY date, id")
    fun trades(): List<TradeRow>

    @Query("SELECT * FROM trade WHERE asset_id = :assetId ORDER BY date DESC, id DESC")
    fun tradesFor(assetId: Long): List<TradeRow>

    @Query("SELECT * FROM trade ORDER BY date, id")
    fun observeTrades(): Flow<List<TradeRow>>

    @Query("SELECT * FROM trade WHERE entry_id = :entryId")
    fun tradeForEntry(entryId: Long): TradeRow?

    /** Removing or reclassifying a budget record must never leave a dangling reference. */
    @Query("UPDATE trade SET entry_id = NULL WHERE entry_id IN (:ids)")
    fun unlinkBudgetEntries(ids: List<Long>)

    @Insert fun insertTrade(t: TradeRow): Long

    @Query("SELECT * FROM trade WHERE id = :id")
    fun trade(id: Long): TradeRow?

    @Query("DELETE FROM trade WHERE id = :id")
    fun deleteTrade(id: Long): Int

    @Update fun updateTrade(t: TradeRow)

    @Query("SELECT * FROM deposit")
    fun deposits(): List<DepositRow>

    @Query("SELECT * FROM deposit")
    fun observeDeposits(): Flow<List<DepositRow>>

    @Upsert fun upsertDeposit(d: DepositRow)

    /** The newest row per asset (ties broken by id). */
    @Query(
        "SELECT * FROM price WHERE id IN (SELECT (SELECT p2.id FROM price p2 WHERE p2.asset_id = p1.asset_id " +
            "ORDER BY p2.at DESC, p2.id DESC LIMIT 1) FROM price p1 GROUP BY p1.asset_id)",
    )
    fun latestPrices(): List<PriceRow>

    @Query("SELECT * FROM price WHERE asset_id = :assetId ORDER BY at DESC, id DESC LIMIT 1")
    fun latestFor(assetId: Long): PriceRow?

    @Query("SELECT COUNT(*) FROM price")
    fun observePriceCount(): Flow<Int>

    @Query("SELECT * FROM price WHERE asset_id = :assetId AND at >= :since ORDER BY at, id")
    fun pricesFor(
        assetId: Long,
        since: LocalDateTime,
    ): List<PriceRow>

    @Query("SELECT * FROM price WHERE at < :before ORDER BY asset_id, at, id")
    fun pricesBefore(before: LocalDateTime): List<PriceRow>

    @Query("SELECT * FROM price WHERE asset_id = :assetId AND origin = 'FEED' ORDER BY at DESC, id DESC LIMIT 1")
    fun latestFeedFor(assetId: Long): PriceRow?

    @Query("SELECT COUNT(*) FROM price WHERE asset_id = :assetId AND origin = 'AGENT_WEB' AND at >= :since")
    fun agentPricesSince(
        assetId: Long,
        since: LocalDateTime,
    ): Int

    @Insert fun insertPrice(p: PriceRow): Long

    /** Keeps the last row (highest id) of each asset's day before [at]; no id list, so no SQLite variable limit. */
    @Query(
        "DELETE FROM price WHERE at < :at AND id NOT IN " +
            "(SELECT MAX(id) FROM price WHERE at < :at GROUP BY asset_id, substr(at, 1, 10))",
    )
    fun compactPricesBefore(at: LocalDateTime)

    @Query("SELECT COUNT(*) FROM entry WHERE id = :id AND kind = 'INVEST'")
    fun investEntryCount(id: Long): Int

    @Query("SELECT * FROM target")
    fun targets(): List<TargetRow>

    @Query("SELECT * FROM target")
    fun observeTargets(): Flow<List<TargetRow>>

    @Upsert fun upsertTarget(t: TargetRow)

    @Query("DELETE FROM target WHERE cls = :cls")
    fun deleteTarget(cls: AssetClass)

    @Query("SELECT * FROM invest_note ORDER BY at DESC, id DESC")
    fun notes(): List<NoteRow>

    @Query("SELECT * FROM invest_note ORDER BY at DESC, id DESC")
    fun observeNotes(): Flow<List<NoteRow>>

    @Insert fun insertNote(n: NoteRow): Long

    @Query("UPDATE invest_note SET hidden_until = :until WHERE id = :id")
    fun hideNote(
        id: Long,
        until: LocalDate,
    )

    /** Budget records of kind INVEST (spec flow B). */
    @Query("SELECT * FROM entry WHERE kind = 'INVEST' ORDER BY date, id")
    fun investEntries(): List<EntryRow>

    @Query("SELECT * FROM entry WHERE kind = 'INVEST' ORDER BY date, id")
    fun observeInvestEntries(): Flow<List<EntryRow>>
}
