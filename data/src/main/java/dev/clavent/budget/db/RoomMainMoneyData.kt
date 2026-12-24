package dev.clavent.budget.db

import android.content.Context
import dev.clavent.budget.MainMoney
import dev.clavent.budget.MainMoneyData
import dev.clavent.budget.SavingGoal
import dev.clavent.invest.InvestRepo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.YearMonth

/**
 * Where the "hide amounts" switch and the saving share live: single values, so preferences, not a table (the budget export file does not carry
 * it). [changes] ticks on every write so the screen re-reads.
 */
class MainMoneyPrefs(context: Context) : dev.clavent.budget.SavingShareStore {
    private val prefs = context.getSharedPreferences("budget_main", Context.MODE_PRIVATE)
    private val tick = MutableStateFlow(0)
    val changes: StateFlow<Int> = tick

    private val hide = MutableStateFlow(prefs.getBoolean(KEY_HIDE, false))

    /** User decision 2026-12-06: hides the main balance, the goals' amounts and the investments' amounts. */
    val hideAmounts: StateFlow<Boolean> = hide

    fun setHideAmounts(on: Boolean) {
        prefs.edit().putBoolean(KEY_HIDE, on).apply()
        hide.value = on
        tick.value += 1
    }

    /** The monthly saving share in kuruş (spec 2026-12-06); the agent sets it, null = not told yet. */
    override fun savingShare(): Long? = if (prefs.contains(KEY_SAVING)) prefs.getLong(KEY_SAVING, 0) else null

    override fun setSavingShare(v: Long?) {
        prefs.edit().apply { if (v == null) remove(KEY_SAVING) else putLong(KEY_SAVING, v) }.apply()
        tick.value += 1
    }

    private companion object {
        const val KEY_HIDE = "hide_amounts"
        const val KEY_SAVING = "saving_share"
    }
}

class RoomMainMoneyData(
    private val db: () -> BudgetDatabase,
    private val prefs: MainMoneyPrefs,
    private val invest: () -> InvestRepo?,
) : MainMoneyData {
    private val dao get() = db().dao()

    // Earlier months as one summed row per kind: the carry never needs single records.
    override fun carried(monthStart: java.time.LocalDate): List<MainMoney.Total> = dao.totalsBefore(monthStart).map { MainMoney.Total(it.kind, it.total) }

    override fun month(monthStart: java.time.LocalDate): List<MainMoney.Dated> =
        dao.entriesBetween(monthStart, monthStart.plusMonths(1)).map { MainMoney.Dated(it.kind, it.amount, it.date) }

    override fun monthlyNets(now: YearMonth): Map<YearMonth, Long> {
        val from = now.minusMonths(MainMoney.PACE_MONTHS.toLong()).atDay(1)
        val entries = dao.entriesBetween(from, now.atDay(1))
        return MainMoney.monthlyNets(entries.map { MainMoney.Dated(it.kind, it.amount, it.date) })
    }

    override fun goals(): List<SavingGoal> = dao.goals().map { it.toGoal() }

    override fun insertGoal(g: SavingGoal): Long = dao.insertGoal(g.toRow(id = 0))

    override fun updateGoal(g: SavingGoal) = dao.updateGoal(g.toRow(g.id))

    override fun deleteGoal(id: Long): Boolean = dao.deleteGoal(id) == 1

    private fun assets() = runCatching { invest()?.view()?.let { v -> v.classes.flatMap { it.assets } + v.cash } }.getOrNull().orEmpty()

    override fun investValue(assetId: Long): Long? = assets().firstOrNull { it.asset.id == assetId }?.valueTry?.let(::investKurus)

    override fun assetName(assetId: Long): String? = assets().firstOrNull { it.asset.id == assetId }?.asset?.name

    override fun findAsset(query: String): Long? {
        val q = query.trim()
        val all = assets().map { it.asset }
        return (all.filter { it.symbol.equals(q, true) || it.name.equals(q, true) }.ifEmpty { all.filter { it.name.contains(q, true) || it.symbol.contains(q, true) } })
            .singleOrNull()?.id
    }

    private fun SavingGoalRow.toGoal() = SavingGoal(id, name, icon, target, due, priority, share, assetId, createdAt)

    private fun SavingGoal.toRow(id: Long) = SavingGoalRow(id, name, icon, target, due, priority, share, assetId, createdAt)
}

/** An investment value in TRY as kuruş, like every budget amount. */
// Public since the :data extraction (G2/A1): BudgetSchemaV5Test in :app exercises the conversion.
fun investKurus(tryValue: java.math.BigDecimal): Long = tryValue.setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).toLong()
