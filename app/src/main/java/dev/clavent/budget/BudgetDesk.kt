package dev.clavent.budget

import android.os.SystemClock
import dev.clavent.ClaventApp
import dev.clavent.assistant.BudgetSignal
import dev.clavent.assistant.CachedValue
import dev.clavent.diag.DiagLog
import dev.clavent.quick.ClaventWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth

/** The numbers other places read from the budget, and what follows a write. */
class BudgetDesk(private val app: ClaventApp) {
    /** Category limit warnings, checked after every budget write; it reads through the same store. */
    val notifier by lazy { BudgetNotifier(app, BudgetNotifier.current(app.budgetStore), app.budgetStore) }

    /** Today's budget number for the widget; re-read at most once a minute, and right after a budget tool writes. */
    val today by lazy {
        CachedValue<Pool?>(60_000, SystemClock::elapsedRealtime) {
            runCatching { poolReader.read(YearMonth.now(), LocalDate.now()) }.getOrNull()
        }
    }

    /** The single pool (spec 2026-12-06): every daily budget number is read through it. */
    val poolReader: PoolReader by lazy {
        PoolReader(
            carried = app.mainMoney::carried,
            month = { ym -> app.budgetStore.read(ym) },
            recurring = { runCatching { app.budgetStore.recurring() }.getOrDefault(emptyList()) },
            share = app.mainMoneyPrefs,
            plan = { app.money.book.plan(it) },
        )
    }

    /** The main balance for the widget and the day strip; re-read at most once a minute, and after every budget write. */
    val balance by lazy {
        CachedValue<Long?>(60_000, SystemClock::elapsedRealtime) {
            runCatching { app.mainMoney.balance() }.getOrNull()
        }
    }

    /** What the budget cards need (month start, income unknown). */
    val signal by lazy {
        CachedValue<BudgetSignal?>(60_000, SystemClock::elapsedRealtime) {
            runCatching {
                val ym = YearMonth.now()
                val m = app.budgetStore.read(ym)
                BudgetSignal(
                    lastMonthExists = app.budgetStore.exists(ym.minusMonths(1)),
                    incomeKnown = poolReader.read(ym, LocalDate.now()).known,
                    entriesThisMonth = m.entries.size,
                )
            }.getOrNull()
        }
    }

    private val writes = MutableStateFlow(0)

    /** Goes up with every write, for what shows the budget outside its own page. */
    val version: StateFlow<Int> = writes

    /** A budget tool wrote: the widget number and the cards follow at once. */
    fun changed() {
        writes.update { it + 1 }
        today.invalidate()
        balance.invalidate()
        checkLimits()
        signal.invalidate()
        ClaventWidget.refresh(app, app.currentTopSuggestion())
        app.refreshSuggestions()
    }

    /** G: warns about category limits off the main thread; a failure is logged without content. */
    fun checkLimits() {
        app.scope.launch(Dispatchers.IO) {
            runCatching { notifier.check() }.onFailure { DiagLog.error("Budget", "limit check", it) }
        }
    }
}
