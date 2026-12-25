package dev.clavent.budget

import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** One line of the month statement; the PDF draws [left] and, right-aligned, [right]. */
data class ReportLine(val style: Style, val left: String, val right: String = "") {
    enum class Style { TITLE, MADE, HEAD, ROW, TOTAL, NOTE }
}

/** The statement's words; the app reads them from strings.xml ([title] and [made] take one `%1$s`). */
data class ReportLabels(
    val title: String,
    val made: String,
    val summary: String,
    val carried: String,
    val income: String,
    val total: String,
    val expense: String,
    val moved: String,
    val end: String,
    val byCategory: String,
    val fixed: String,
    val paid: String,
    val waiting: String,
    val records: String,
    val note: String,
)

/** Spec 2026-12-06 "PDF içeriği": summary, spending by category, fixed costs, every record, the investment note. */
object BudgetReport {
    private val MADE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
    private val DAY = DateTimeFormatter.ofPattern("dd.MM")

    fun lines(
        monthLabel: String,
        pool: Pool,
        month: Month,
        recurring: List<Recurring>,
        made: LocalDateTime,
        t: ReportLabels,
    ): List<ReportLine> {
        val own = month.entries.filter { YearMonth.from(it.date) == month.ym }
        val out = mutableListOf<ReportLine>()
        out += ReportLine(ReportLine.Style.TITLE, t.title.format(monthLabel))
        out += ReportLine(ReportLine.Style.MADE, t.made.format(made.format(MADE)))

        out += ReportLine(ReportLine.Style.HEAD, t.summary)
        out += ReportLine(ReportLine.Style.ROW, t.carried, Money.format(pool.carried))
        out += ReportLine(ReportLine.Style.ROW, t.income, Money.format(pool.income))
        out += ReportLine(ReportLine.Style.TOTAL, t.total, Money.format(pool.carried + pool.income))
        out += ReportLine(ReportLine.Style.ROW, t.expense, Money.format(pool.out - pool.savingMoved))
        out += ReportLine(ReportLine.Style.ROW, t.moved, Money.format(pool.savingMoved))
        out += ReportLine(ReportLine.Style.TOTAL, t.end, Money.format(pool.balance))

        val cats = BudgetMath.categories(month.copy(entries = own))
        if (cats.isNotEmpty()) {
            out += ReportLine(ReportLine.Style.HEAD, t.byCategory)
            cats.forEach { (name, sum) -> out += ReportLine(ReportLine.Style.ROW, name, Money.format(sum)) }
        }

        val waiting = BudgetPool.fixedLeft(month.ym, recurring).toSet()
        val fixed =
            recurring.filter { r ->
                val end = r.end
                r.active && r.kind == Kind.FIXED && !r.start.isAfter(month.ym) &&
                    (end == null || !end.isBefore(month.ym))
            }.sortedBy { it.day }
        if (fixed.isNotEmpty()) {
            out += ReportLine(ReportLine.Style.HEAD, t.fixed)
            fixed.forEach { r ->
                out += ReportLine(ReportLine.Style.ROW, r.note.ifBlank { r.category }, "${Money.format(r.amount)} · ${if (r in waiting) t.waiting else t.paid}")
            }
        }

        out += ReportLine(ReportLine.Style.HEAD, t.records)
        own.sortedWith(compareBy({ it.date }, { it.id })).forEach { e ->
            val sign =
                when (MainMoney.sign(e.kind)) {
                    1 -> "+"
                    -1 -> "−"
                    else -> ""
                }
            val left = e.date.format(DAY) + " " + e.category + if (e.note.isNotBlank()) " · ${e.note}" else ""
            out += ReportLine(ReportLine.Style.ROW, left, sign + Money.format(e.amount))
        }
        out += ReportLine(ReportLine.Style.NOTE, t.note)
        return out
    }
}
