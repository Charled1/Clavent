package dev.clavent.budget.db

import androidx.room.TypeConverter
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.invest.AssetClass
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** ISO dates and enum names: readable in the database file and stable across enum reordering. */
class Converters {
    @TypeConverter fun dateToText(d: LocalDate): String = d.toString()

    @TypeConverter fun textToDate(s: String): LocalDate = LocalDate.parse(s)

    @TypeConverter fun kindToText(k: Kind): String = k.name

    @TypeConverter fun textToKind(s: String): Kind = Kind.valueOf(s)

    @TypeConverter fun sourceToText(s: EntrySource): String = s.name

    @TypeConverter fun textToSource(s: String): EntrySource = EntrySource.valueOf(s)

    /** Exact decimals as plain text (quantities and prices of the investment tables). */
    @TypeConverter fun decimalToText(d: BigDecimal): String = d.toPlainString()

    @TypeConverter fun textToDecimal(s: String): BigDecimal = BigDecimal(s)

    /** Fixed-width text, so the column sorts in time order. */
    @TypeConverter fun dateTimeToText(t: LocalDateTime): String = t.withNano(0).format(DATE_TIME)

    @TypeConverter fun textToDateTime(s: String): LocalDateTime = LocalDateTime.parse(s)

    @TypeConverter fun classToText(c: AssetClass): String = c.name

    @TypeConverter fun textToClass(s: String): AssetClass = AssetClass.valueOf(s)

    @TypeConverter fun sideToText(s: TradeSide): String = s.name

    @TypeConverter fun textToSide(s: String): TradeSide = TradeSide.valueOf(s)

    @TypeConverter fun tradeSourceToText(s: TradeSource): String = s.name

    @TypeConverter fun textToTradeSource(s: String): TradeSource = TradeSource.valueOf(s)

    @TypeConverter fun originToText(o: PriceOrigin): String = o.name

    @TypeConverter fun textToOrigin(s: String): PriceOrigin = PriceOrigin.valueOf(s)

    private companion object {
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    }
}
