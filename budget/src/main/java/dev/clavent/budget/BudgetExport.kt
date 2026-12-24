package dev.clavent.budget

import android.content.Context
import dev.clavent.budget.R
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** Spec 2026-12-06: the month PDF from the screen (⤓) and from budget_export, built the same way. */
object BudgetExport {
    fun labels(c: Context) =
        ReportLabels(
            title = c.getString(R.string.budget_pdf_title),
            made = c.getString(R.string.budget_pdf_made),
            summary = c.getString(R.string.budget_pdf_summary),
            carried = c.getString(R.string.budget_pdf_carried),
            income = c.getString(R.string.budget_pdf_income),
            total = c.getString(R.string.budget_pdf_total),
            expense = c.getString(R.string.budget_pdf_expense),
            moved = c.getString(R.string.budget_pdf_moved),
            end = c.getString(R.string.budget_pdf_end),
            byCategory = c.getString(R.string.budget_pdf_by_category),
            fixed = c.getString(R.string.budget_pdf_fixed),
            paid = c.getString(R.string.budget_pdf_paid),
            waiting = c.getString(R.string.budget_pdf_waiting),
            records = c.getString(R.string.budget_pdf_records),
            note = c.getString(R.string.budget_pdf_note),
        )

    fun monthLabel(
        ym: YearMonth,
        locale: Locale,
    ): String = ym.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) } + " " + ym.year

    /** Writes the PDF (blocking: call off the main thread) and returns it. */
    fun write(
        c: Context,
        pool: PoolReader,
        month: (YearMonth) -> Month,
        recurring: () -> List<Recurring>,
        ym: YearMonth,
    ): File {
        val locale = c.resources.configuration.locales[0]
        val lines = BudgetReport.lines(monthLabel(ym, locale), pool.read(ym, LocalDate.now()), month(ym), recurring(), LocalDateTime.now(), labels(c))
        return BudgetPdf.write(c, lines, ym)
    }
}
