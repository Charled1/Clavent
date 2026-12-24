package dev.clavent.budget.db

import android.database.SQLException
import dev.clavent.budget.BudgetRules
import dev.clavent.budget.BudgetStore
import dev.clavent.budget.CategoryMatch
import dev.clavent.budget.Entry
import dev.clavent.budget.EntryDiff
import dev.clavent.budget.Kind
import dev.clavent.budget.Month
import dev.clavent.budget.PlanRow
import dev.clavent.budget.Recurring
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth

/**
 * The budget tools' store on Room (ADR-0034). Same month semantics as the Markdown note (ADR-0018): a month without
 * data reads as last month's plan, and its first write starts from that plan. Database failures surface as
 * [IOException] so the tools show their "could not write" text instead of crashing.
 */
class RoomBudgetStore(
    private val db: () -> BudgetDatabase,
    private val clock: () -> Long = System::currentTimeMillis,
) : BudgetStore,
    BudgetRules {
    constructor(db: BudgetDatabase, clock: () -> Long = System::currentTimeMillis) : this({ db }, clock)

    private val dao get() = db().dao()
    private val lock = Any()

    override fun folder(): File? = null

    override fun exists(ym: YearMonth): Boolean = guarded { hasData(ym) }

    override fun read(ym: YearMonth): Month = guarded { readMonth(ym) }

    override fun update(
        ym: YearMonth,
        change: (Month) -> Month,
    ): Month =
        guarded {
            synchronized(lock) {
                db().runInTransaction<Month> {
                    val current = readMonth(ym)
                    val next = change(current)
                    if (!hasData(ym) || next.plan != current.plan) {
                        val rows = next.plan.map { PlanRowEntity(ym = key(ym), name = it.name, kind = it.kind, amount = it.amount) }
                        dao.replacePlan(key(ym), rows)
                    }
                    writeEntries(ym, current.entries, next.entries)
                    readMonth(ym)
                }
            }
        }

    /** The month as the screen sees it; re-emits whenever a record or plan line changes. */
    fun observeMonth(ym: YearMonth): Flow<Month> =
        combine(
            dao.observeEntriesBetween(ym.atDay(1), ym.plusMonths(1).atDay(1)),
            dao.observePlanFor(key(ym)),
            dao.observePlanFor(key(ym.minusMonths(1))),
        ) { rows, plan, previousPlan ->
            val entries = rows.map(::toEntry).sortedWith(compareBy({ it.date }, { it.id }))
            val shownPlan = if (entries.isEmpty() && plan.isEmpty()) previousPlan else plan
            Month(ym, shownPlan.map(::toPlan), entries, 0)
        }

    /** Records in `[from, toExclusive)`, newest first. */
    fun observeRange(
        from: LocalDate,
        toExclusive: LocalDate,
    ): Flow<List<Entry>> = dao.observeEntriesBetween(from, toExclusive).map { rows -> rows.map(::toEntry) }

    override fun limits(): Map<String, Long> =
        guarded {
            val names = dao.categories().associate { it.id to it.name }
            dao.limits().mapNotNull { l -> names[l.categoryId]?.let { it to l.amount } }.toMap()
        }

    /** Limits by category name as the screen sees them; re-emits when a limit or a category changes. */
    fun observeLimits(): Flow<Map<String, Long>> =
        combine(dao.observeLimits(), dao.observeCategories()) { limits, cats ->
            val names = cats.associate { it.id to it.name }
            limits.mapNotNull { l -> names[l.categoryId]?.let { it to l.amount } }.toMap()
        }

    override fun setLimit(
        category: String,
        amount: Long?,
    ): Boolean =
        guarded {
            synchronized(lock) {
                val row = CategoryMatch.find(category.trim(), dao.categories()) ?: return@synchronized false
                if (amount == null) dao.deleteLimit(row.id) else dao.upsertLimit(CategoryLimitRow(row.id, amount))
                true
            }
        }

    override fun recurring(): List<Recurring> =
        guarded {
            val names = dao.categories().associate { it.id to it.name }
            dao.recurring().map { toRecurring(it, names) }
        }

    /** Recurring records as the screen sees them. */
    fun observeRecurring(): Flow<List<Recurring>> =
        combine(dao.observeRecurring(), dao.observeCategories()) { rows, cats ->
            val names = cats.associate { it.id to it.name }
            rows.map { toRecurring(it, names) }
        }

    override fun saveRecurring(r: Recurring): Long =
        guarded {
            synchronized(lock) {
                db().runInTransaction<Long> {
                    val row = recurringRow(r, categoryFor(r.category, r.kind))
                    if (r.id == 0L) {
                        dao.insertRecurring(row.copy(id = 0))
                    } else {
                        dao.updateRecurring(row)
                        r.id
                    }
                }
            }
        }

    override fun removeRecurring(id: Long): Boolean = guarded { synchronized(lock) { dao.deleteRecurring(id) > 0 } }

    override fun postRecurring(
        id: Long,
        entries: List<Entry>,
        through: YearMonth,
    ) = guarded {
        synchronized(lock) {
            db().runInTransaction {
                val stored = dao.recurringById(id) ?: return@runInTransaction
                val done = stored.lastPostedYm?.let(YearMonth::parse)
                if (done != null && !through.isAfter(done)) return@runInTransaction
                val now = clock()
                // A month's first write starts from last month's plan (as update() does), so approving into an empty
                // month does not drop the plan the screen was showing.
                entries.map { YearMonth.from(it.date) }.distinct().filterNot(::hasData).forEach { ym ->
                    dao.replacePlan(key(ym), dao.planFor(key(ym.minusMonths(1))))
                }
                entries.forEach { e -> dao.insertEntry(row(e, categoryFor(e)).copy(id = 0, createdAt = now, updatedAt = now)) }
                dao.updateRecurring(stored.copy(lastPostedYm = key(through)))
            }
        }
    }

    private fun toRecurring(
        r: RecurringRow,
        names: Map<Long, String>,
    ) = Recurring(
        id = r.id,
        category = names[r.categoryId].orEmpty(),
        kind = r.kind,
        amount = r.amount,
        note = r.note,
        day = r.dayOfMonth,
        start = YearMonth.parse(r.startYm),
        end = r.endYm?.let(YearMonth::parse),
        active = r.active,
        lastPosted = r.lastPostedYm?.let(YearMonth::parse),
    )

    private fun recurringRow(
        r: Recurring,
        categoryId: Long,
    ) = RecurringRow(
        id = r.id,
        categoryId = categoryId,
        kind = r.kind,
        amount = r.amount,
        note = r.note,
        dayOfMonth = r.day.coerceIn(1, 31),
        startYm = key(r.start),
        endYm = r.end?.let(::key),
        active = r.active,
        lastPostedYm = r.lastPosted?.let(::key),
    )

    private fun hasData(ym: YearMonth) = dao.hasMonth(ym.atDay(1), ym.plusMonths(1).atDay(1), key(ym))

    private fun readMonth(ym: YearMonth): Month {
        val names = dao.categories().associate { it.id to it.name }
        val entries =
            dao.entriesBetween(ym.atDay(1), ym.plusMonths(1).atDay(1)).map { r ->
                Entry(r.date, r.amount, r.kind, names[r.categoryId].orEmpty(), r.note, r.method, r.id, r.source)
            }
        val plan = if (hasData(ym)) dao.planFor(key(ym)) else dao.planFor(key(ym.minusMonths(1)))
        return Month(ym, plan.map(::toPlan), entries, 0)
    }

    private fun writeEntries(
        ym: YearMonth,
        before: List<Entry>,
        after: List<Entry>,
    ) {
        val diff = EntryDiff.diff(before, after)
        val unlinked = diff.deletedIds.toList() + diff.updated.filter { it.kind != Kind.INVEST }.map { it.id }
        unlinked.chunked(500).forEach { db().investDao().unlinkBudgetEntries(it) }
        if (diff.deletedIds.isNotEmpty()) dao.deleteEntries(diff.deletedIds)
        val now = clock()
        val stored = dao.entriesBetween(ym.atDay(1), ym.plusMonths(1).atDay(1)).associateBy { it.id }
        diff.updated.forEach { e ->
            val old = stored[e.id] ?: return@forEach
            dao.updateEntry(row(e, categoryFor(e)).copy(id = e.id, createdAt = old.createdAt, updatedAt = now))
        }
        diff.inserted.forEach { e -> dao.insertEntry(row(e, categoryFor(e)).copy(id = 0, createdAt = now, updatedAt = now)) }
    }

    private fun categoryFor(e: Entry): Long = categoryFor(e.category, e.kind)

    private fun categoryFor(
        category: String,
        kind: Kind,
    ): Long {
        val name = category.trim().ifEmpty { OTHER }
        CategoryMatch.find(name, dao.categories())?.let { return it.id }
        return dao.insertCategory(CategoryRow(name = name, kind = kind, icon = "other", color = NEW_CATEGORY_COLOR))
    }

    private fun row(
        e: Entry,
        categoryId: Long,
    ) = EntryRow(
        date = e.date,
        amount = e.amount,
        kind = e.kind,
        categoryId = categoryId,
        note = e.note,
        method = e.method,
        source = e.source,
        createdAt = 0,
        updatedAt = 0,
    )

    private fun toEntry(r: EntryWithCategory) =
        Entry(r.entry.date, r.entry.amount, r.entry.kind, r.category.name, r.entry.note, r.entry.method, r.entry.id, r.entry.source)

    private fun toPlan(p: PlanRowEntity) = PlanRow(p.name, p.kind, p.amount)

    private inline fun <T> guarded(block: () -> T): T =
        try {
            block()
        } catch (e: SQLException) {
            throw IOException(e)
        }

    private companion object {
        const val OTHER = "Diğer"
        const val NEW_CATEGORY_COLOR = 0xFF9E9E9EL

        fun key(ym: YearMonth) = ym.toString()
    }
}
