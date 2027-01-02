package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/** One limit the plan would change; null is no limit. */
@Serializable
data class DraftLimit(
    val category: String,
    val was: Long?,
    val now: Long?,
    /** What was spent there a month, over the months of the basis. */
    val usual: Long,
)

/** What the plan stands on, counted from the records when it was made. */
@Serializable
data class DraftBasis(
    /** Full months before this one that have records, at most [BudgetDrafts.MONTHS]. */
    val months: Int,
    val records: Int,
    val spending: Long,
    val incomeLow: Long,
    val incomeHigh: Long,
    /** Bank lines nobody has confirmed yet: money the records do not know. */
    val waiting: Int,
)

enum class DraftState { OPEN, APPLIED, UNDONE }

@Serializable
data class BudgetDraft(
    val id: Int,
    val month: String,
    val basis: DraftBasis,
    val limits: List<DraftLimit>,
    /** The monthly saving the plan would set; null leaves it as it is. */
    val saving: Long? = null,
    val savingWas: Long? = null,
    val why: String = "",
    val state: DraftState = DraftState.OPEN,
    /** What the user had changed since, so the plan left it alone. */
    val kept: List<String> = emptyList(),
) {
    /** The name [kept] uses for the saving. */
    val savingKept: Boolean get() = SAVING in kept

    companion object {
        const val SAVING = "*saving*"
    }
}

@Serializable
private data class DraftBook(val drafts: List<BudgetDraft> = emptyList())

enum class DraftDone { YES, OLD, NOT_OPEN, FAILED }

/**
 * Plans the agent drafts and only the user's tap puts into force (#50). A plan sets category limits and the monthly saving,
 * nothing else: no record is written or removed and no money moves. A value the user changed after the draft stays theirs.
 */
class BudgetDrafts(
    private val file: File,
    private val rules: BudgetRules,
    private val share: SavingShareStore,
    private val read: (YearMonth) -> Month,
    private val today: () -> LocalDate = LocalDate::now,
    private val waiting: () -> Int = { 0 },
    private val changed: () -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state by lazy { MutableStateFlow(load().drafts) }
    val state: StateFlow<List<BudgetDraft>> get() = _state

    /** Category names in use, for a question the agent asked with a name nobody knows. */
    class UnknownCategory(val name: String, val known: List<String>) : IllegalArgumentException(name)

    @Synchronized
    fun make(
        limits: Map<String, Long?>,
        saving: Long?,
        why: String,
    ): BudgetDraft {
        val now = YearMonth.from(today())
        val past = (1..MONTHS).map { read(now.minusMonths(it.toLong())) }.filter { it.entries.isNotEmpty() }
        val set = rules.limits()
        val month = read(now)
        val known = (set.keys + (past + month).flatMap { m -> m.plan.map { it.name } + m.entries.filter { it.spending }.map { it.category.trim() } }).distinctBy(::key)
        val rows =
            limits.map { (asked, amount) ->
                val name = known.firstOrNull { key(it) == key(asked) } ?: throw UnknownCategory(asked, known)
                DraftLimit(name, set.of(name), amount, if (past.isEmpty()) 0 else past.sumOf { LimitAlerts.spent(it, name) } / past.size)
            }.distinctBy { key(it.category) }
        val incomes = past.map { m -> m.entries.filter { it.kind == Kind.INCOME }.sumOf { it.amount } }
        val basis =
            DraftBasis(
                months = past.size,
                records = past.sumOf { it.entries.size },
                spending = if (past.isEmpty()) 0 else past.sumOf { m -> m.entries.filter { it.spending }.sumOf { it.amount } } / past.size,
                incomeLow = incomes.minOrNull() ?: 0,
                incomeHigh = incomes.maxOrNull() ?: 0,
                waiting = waiting(),
            )
        val draft = BudgetDraft((_state.value.maxOfOrNull { it.id } ?: 0) + 1, now.toString(), basis, rows, saving, share.savingShare(), why.take(WHY))
        save((_state.value + draft).takeLast(KEEP))
        return draft
    }

    /** A plan is for the month it was made in: next month its figures say something else. */
    fun old(draft: BudgetDraft): Boolean = draft.month != YearMonth.from(today()).toString()

    /** Every value is read back; if one did not land, all go back to what they were. */
    @Synchronized
    fun apply(id: Int): DraftDone {
        val draft = _state.value.firstOrNull { it.id == id && it.state != DraftState.APPLIED } ?: return DraftDone.NOT_OPEN
        if (old(draft)) return DraftDone.OLD
        return put(draft, DraftState.APPLIED)
    }

    @Synchronized
    fun undo(id: Int): DraftDone {
        val draft = _state.value.firstOrNull { it.id == id && it.state == DraftState.APPLIED } ?: return DraftDone.NOT_OPEN
        return put(draft, DraftState.UNDONE)
    }

    private fun put(
        draft: BudgetDraft,
        to: DraftState,
    ): DraftDone {
        fun <T> way(
            was: T,
            now: T,
        ) = if (to == DraftState.APPLIED) was to now else now to was
        val before = rules.limits()
        val savingBefore = share.savingShare()
        val kept = if (to == DraftState.UNDONE) draft.kept.toMutableList() else mutableListOf()
        val rows = draft.limits.filter { it.category !in kept }
        val done = mutableListOf<DraftLimit>()
        var fine =
            rows.all { row ->
                val (from, next) = way(row.was, row.now)
                if (before.of(row.category) != from) {
                    kept += row.category
                    true
                } else {
                    done += row
                    rules.setLimit(row.category, next) && rules.limits().of(row.category) == next
                }
            }
        if (fine && draft.saving != null && !draft.savingKept) {
            val (from, next) = way(draft.savingWas, draft.saving)
            if (savingBefore != from) {
                kept += BudgetDraft.SAVING
            } else {
                share.setSavingShare(next)
                fine = share.savingShare() == next
            }
        }
        if (!fine) {
            done.forEach { rules.setLimit(it.category, before.of(it.category)) }
            share.setSavingShare(savingBefore)
            changed()
            return DraftDone.FAILED
        }
        save(_state.value.map { if (it.id == draft.id) draft.copy(state = to, kept = kept) else it })
        changed()
        return DraftDone.YES
    }

    private val Entry.spending get() = kind == Kind.FIXED || kind == Kind.VARIABLE

    private fun key(s: String) = SuggestionRules.fold(s.trim())

    private fun Map<String, Long>.of(category: String): Long? = entries.firstOrNull { key(it.key) == key(category) }?.value

    private fun save(drafts: List<BudgetDraft>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(DraftBook.serializer(), DraftBook(drafts)))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "budget drafts not written" }
        }
        _state.value = drafts
    }

    private fun load(): DraftBook {
        if (!file.isFile) return DraftBook()
        // Old plans are only for looking back: a file that cannot be read starts an empty list, and no limit depends on it.
        return runCatching { json.decodeFromString(DraftBook.serializer(), file.readText()) }.getOrDefault(DraftBook())
    }

    companion object {
        const val MONTHS = 3
        private const val KEEP = 12
        private const val WHY = 300
    }
}
