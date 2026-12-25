package dev.clavent.goals

import dev.clavent.budget.Entry
import dev.clavent.budget.InMemorySavingShare
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.MainMoneyData
import dev.clavent.budget.MainMoneyService
import dev.clavent.budget.Month
import dev.clavent.budget.PoolReader
import dev.clavent.budget.Recurring
import dev.clavent.budget.SavingGoal
import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.health.Reading
import dev.clavent.money.MoneyBook
import dev.clavent.money.MoneyPorts
import dev.clavent.money.MoneyStore
import dev.clavent.signal.Area
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** An invented autumn in the budget and health stores, read through the services the area screens use. */
internal class GoalLife(dir: File) : MainMoneyData {
    val today: LocalDate = LocalDate.of(2026, 12, 23)
    val zone: ZoneId = ZoneId.systemDefault()
    val entries = mutableListOf<Entry>()
    val limits = mutableMapOf("Yemek" to 900_000L)
    val savings = mutableListOf(SavingGoal(7, "Tatil", "travel", 6_000_000, LocalDate.of(2027, 6, 15), 1, null, null, 0))
    val health = InMemoryHealthRepo()
    val prefs = MemoryHealthPrefs()
    val closed = mutableSetOf<Area>()
    private val share = InMemorySavingShare()

    private fun row(
        day: LocalDate,
        lira: Long,
        kind: Kind,
        category: String,
    ) = entries.add(Entry(day, lira * 100, kind, category, "", "", id = entries.size + 1L))

    init {
        var d = LocalDate.of(2026, 9, 1)
        while (d <= today) {
            if (d.dayOfMonth == 1) row(d, 42_000, Kind.INCOME, "Maaş")
            if (d.dayOfMonth == 5) row(d, 25_000, Kind.FIXED, "Fatura")
            row(d, 280L + d.dayOfMonth % 5 * 20, Kind.VARIABLE, "Yemek")
            if (d.dayOfMonth % 7 == 0) row(d, 700, Kind.VARIABLE, "Market")
            d = d.plusDays(1)
        }
    }

    private fun before(day: LocalDate) = entries.filter { it.date < day }.groupBy { it.kind }.map { (k, l) -> MainMoney.Total(k, l.sumOf { it.amount }) }

    override fun carried(monthStart: LocalDate) = before(monthStart)

    override fun month(monthStart: LocalDate) = entries.filter { YearMonth.from(it.date) == YearMonth.from(monthStart) }.map { MainMoney.Dated(it.kind, it.amount, it.date) }

    override fun monthlyNets(now: YearMonth) = MainMoney.monthlyNets(entries.map { MainMoney.Dated(it.kind, it.amount, it.date) })

    override fun goals(): List<SavingGoal> = savings.toList()

    override fun insertGoal(g: SavingGoal): Long = (savings.maxOfOrNull { it.id } ?: 0).plus(1).also { savings += g.copy(id = it) }

    override fun updateGoal(g: SavingGoal) {
        savings.replaceAll { if (it.id == g.id) g else it }
    }

    override fun deleteGoal(id: Long) = savings.removeAll { it.id == id }

    override fun investValue(assetId: Long): Long? = null

    override fun assetName(assetId: Long): String? = null

    override fun findAsset(query: String): Long? = null

    private val pool = PoolReader(::carried, { ym -> Month(ym, emptyList(), entries.filter { YearMonth.from(it.date) == ym }) }, { emptyList() }, share) { book.plan(it) }

    val book: MoneyBook =
        MoneyBook(
            MoneyStore(File(dir, "money.json")),
            object : MoneyPorts {
                override fun month(ym: YearMonth) = entries.filter { YearMonth.from(it.date) == ym }

                override fun recurring() = emptyList<Recurring>()

                override fun limits() = limits

                override fun balanceBefore(day: LocalDate) = before(day).sumOf { MainMoney.sign(it.kind) * it.amount }

                override fun pool(today: LocalDate) = pool.read(YearMonth.from(today), today)

                override fun add(entry: Entry) {
                    entries += entry
                }

                override fun savingShare() = share.savingShare()

                override fun setSavingShare(v: Long?) = share.setSavingShare(v)

                override fun funds() = emptyList<Pair<String, String>>()

                override fun lastUsed(name: String): LocalDate? = null

                override fun changed() = Unit
            },
        )

    val money = MainMoneyService(this, today = { today })

    val records = GoalRecords(money, book, health, prefs, { it !in closed }, { 412 }, { _, _ -> emptyList() }, { null }, { today }, zone)
    val meters = Meters(records)

    /** One reading at noon; null leaves the day without a record. */
    fun day(
        metric: HealthMetric,
        back: Long,
        value: Double?,
    ) = runBlocking {
        if (value != null) {
            val at = today.minusDays(back).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
            health.upsert(Measurement(metric = metric, takenAt = at, reading = Reading(value), source = "test"))
        }
    }
}
