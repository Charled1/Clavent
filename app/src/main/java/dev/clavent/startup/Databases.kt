package dev.clavent.startup

import android.content.Context
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.diag.DiagLog
import dev.clavent.health.db.HealthDatabase
import dev.clavent.memory.db.MemoryDatabase
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The three Room databases, each built on first access only (perf report #3). The stores get providers, so none of this
 * runs while the app starts; [preOpen] opens the real files on IO, so that a broken one shows the recovery screen.
 */
class Databases(private val context: Context) {
    /** Set when a database cannot open: MainActivity shows the recovery screen instead of the app. The broken file is never deleted. */
    val failure = MutableStateFlow<StartupFailure?>(null)

    private val memoryDb = DeferredDatabase("memory.db", ::report, { MemoryDatabase.open(context) }, { it.openHelper.writableDatabase })
    private val budgetDb = DeferredDatabase("budget.db", ::report, { BudgetDatabase.open(context) }, { it.openHelper.writableDatabase })
    private val healthDb = DeferredDatabase("health.db", ::report, { HealthDatabase.open(context) }, { it.openHelper.writableDatabase })

    /** Screen memory, notification history and summaries (ADR-0035). */
    val memory: MemoryDatabase get() = memoryDb.get()

    /** The budget (ADR-0034). */
    val budget: BudgetDatabase get() = budgetDb.get()

    /** Health readings (ADR-0045). */
    val health: HealthDatabase get() = healthDb.get()

    fun preOpen() {
        memoryDb.preOpen()
        budgetDb.preOpen()
        healthDb.preOpen()
    }

    private fun report(
        failure: StartupFailure,
        e: Throwable,
    ) {
        this.failure.value = failure
        DiagLog.error("startup", "database ${failure.database} failed to open", e)
    }
}
