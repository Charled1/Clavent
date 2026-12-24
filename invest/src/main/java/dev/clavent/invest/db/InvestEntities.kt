package dev.clavent.invest.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.clavent.invest.AssetClass
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

enum class TradeSide { BUY, SELL }

/** Where a trade came from: the chat, a budget "Yatırım" record, the manual form, or the opening holdings. */
enum class TradeSource { CHAT, BUDGET, MANUAL, OPENING }

/** FEED: a price reader; AGENT_WEB: the agent found it on the web (fallback, shown as such). */
enum class PriceOrigin { FEED, AGENT_WEB }

/** One holding line. [currency] is the price currency: "TRY" or "USD". */
@Entity(tableName = "asset", indices = [Index(value = ["cls", "symbol"], unique = true)])
data class AssetRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cls: AssetClass,
    val symbol: String,
    val name: String,
    val currency: String,
    val archived: Boolean = false,
)

/** A buy or sell. Quantities and prices are exact decimals. [entryId] links a budget "Yatırım" record (at most once). */
@Entity(
    tableName = "trade",
    foreignKeys = [ForeignKey(entity = AssetRow::class, parentColumns = ["id"], childColumns = ["asset_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("asset_id"), Index(value = ["entry_id"], unique = true)],
)
data class TradeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val side: TradeSide,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val currency: String,
    val date: LocalDate,
    val source: TradeSource,
    @ColumnInfo(name = "entry_id") val entryId: Long?,
)

/** A time deposit; [annualRate] is a percentage (42 = %42), [net] says it is after withholding tax. */
@Entity(
    tableName = "deposit",
    foreignKeys = [ForeignKey(entity = AssetRow::class, parentColumns = ["id"], childColumns = ["asset_id"], onDelete = ForeignKey.CASCADE)],
)
data class DepositRow(
    @PrimaryKey @ColumnInfo(name = "asset_id") val assetId: Long,
    val principal: BigDecimal,
    @ColumnInfo(name = "annual_rate") val annualRate: BigDecimal,
    val start: LocalDate,
    val end: LocalDate,
    val bank: String,
    val net: Boolean,
    val closed: Boolean = false,
)

/** A recorded price; history is kept for the chart. [source]: "yahoo", "binance", "tefas" or "agent". */
@Entity(
    tableName = "price",
    foreignKeys = [ForeignKey(entity = AssetRow::class, parentColumns = ["id"], childColumns = ["asset_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["asset_id", "at"])],
)
data class PriceRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "asset_id") val assetId: Long,
    val at: LocalDateTime,
    val price: BigDecimal,
    val currency: String,
    val source: String,
    val origin: PriceOrigin,
)

/** Target share of a class, in percent. Targets need not add up to 100. */
@Entity(tableName = "target")
data class TargetRow(
    @PrimaryKey val cls: AssetClass,
    val percent: Int,
)

/** An assistant note. [scope]: "ALL", an AssetClass name, or "asset:<id>". Hidden through [hiddenUntil] (inclusive). */
@Entity(tableName = "invest_note")
data class NoteRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: LocalDateTime,
    val scope: String,
    val text: String,
    @ColumnInfo(name = "hidden_until") val hiddenUntil: LocalDate? = null,
)
