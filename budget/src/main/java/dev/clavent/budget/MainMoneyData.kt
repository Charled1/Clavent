package dev.clavent.budget

import java.time.LocalDate
import java.time.YearMonth

// G2/A1: extracted from MainMoneyTools.kt (app) so the Room implementation in :data can use it
// without depending on the app's tool layer.

/** What the main balance and the goals need from storage (Room in :data, a fake in tests). */
interface MainMoneyData {
    /** Each kind's total over the records dated before [monthStart]: what earlier months carry over. */
    fun carried(monthStart: LocalDate): List<MainMoney.Total>

    /** Only records in the calendar month beginning at [monthStart]. */
    fun month(monthStart: LocalDate): List<MainMoney.Dated>

    /** What each month put aside ([MainMoney.monthlyNets]), for the months the pace looks at. */
    fun monthlyNets(now: YearMonth): Map<YearMonth, Long>

    fun goals(): List<SavingGoal>

    fun insertGoal(g: SavingGoal): Long

    fun updateGoal(g: SavingGoal)

    fun deleteGoal(id: Long): Boolean

    /** A portfolio holding's value in TL; null when it cannot be priced. */
    fun investValue(assetId: Long): Long?

    fun assetName(assetId: Long): String?

    /** The holding whose name or symbol matches [query]; null when none or several. */
    fun findAsset(query: String): Long?
}
