package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

enum class Kind(val label: String) {
    INCOME("gelir"),
    FIXED("sabit"),
    VARIABLE("değişken"),
    INVEST("yatırım"),
    SAVING("birikim"),
    TRANSFER("transfer"),
    ;

    companion object {
        fun parse(s: String): Kind? =
            SuggestionRules.fold(s.trim()).let { f -> entries.firstOrNull { SuggestionRules.fold(it.label) == f } }
    }
}

data class PlanRow(val name: String, val kind: Kind, val amount: Long)

/** [id] is the store row (0 = not stored yet; the Markdown note has none); [source] where the record came from. */
data class Entry(
    val date: LocalDate,
    val amount: Long,
    val kind: Kind,
    val category: String,
    val note: String,
    val method: String,
    val id: Long = 0,
    val source: EntrySource = EntrySource.CHAT,
)

data class Month(val ym: YearMonth, val plan: List<PlanRow>, val entries: List<Entry>, val unreadable: Int)

/**
 * The monthly budget note in the vault (ADR-0018): `<dir>/YYYY-MM.md`, the single source of truth. Only the `## Plan` and
 * `## Kayıtlar` tables are ever rewritten; every other line (notes, comments, other sections, rows we can't read) stays.
 */
class BudgetFile(private val dir: () -> File) : BudgetStore {
    override fun folder(): File = dir()

    override fun exists(ym: YearMonth): Boolean = file(ym).isFile

    /** A month without a note yet reads as last month's plan (what its note will open with), so today's number shows at once. */
    override fun read(ym: YearMonth): Month =
        synchronized(LOCK) {
            val f = file(ym)
            if (f.isFile) return parse(ym, runCatching { f.readText() }.getOrDefault(""))
            val previous = file(ym.minusMonths(1))
            val plan = if (previous.isFile) parse(ym, runCatching { previous.readText() }.getOrDefault("")).plan else emptyList()
            Month(ym, plan, emptyList(), 0)
        }

    /** Re-reads the note, applies [change], writes back only our two tables. A new month starts with last month's plan. */
    override fun update(
        ym: YearMonth,
        change: (Month) -> Month,
    ): Month =
        synchronized(LOCK) {
            val f = file(ym)
            val isNew = !f.isFile
            val text = if (isNew) template(ym) else f.readText()
            val parsed = parse(ym, text)
            val current = if (isNew && exists(ym.minusMonths(1))) parsed.copy(plan = read(ym.minusMonths(1)).plan) else parsed
            val next = change(current)
            var out = writeTable(text, PLAN, PLAN_HEAD, next.plan, ::parsePlan, ::planCells)
            out = writeTable(out, ENTRIES, ENTRY_HEAD, next.entries, ::parseEntry, ::entryCells)
            dir().mkdirs()
            f.writeText(out)
            parse(ym, out)
        }

    private fun file(ym: YearMonth) = File(dir(), "$ym.md")

    private fun parse(
        ym: YearMonth,
        text: String,
    ): Month {
        val lines = text.lines()
        val planRows = tableRows(lines, PLAN)
        val entryRows = tableRows(lines, ENTRIES)
        val plan = planRows.mapNotNull { parsePlan(it) }
        val entries = entryRows.mapNotNull { parseEntry(it) }
        return Month(ym, plan, entries, planRows.size - plan.size + entryRows.size - entries.size)
    }

    companion object {
        private val LOCK = Any()
        const val TAG = "claude-phone/butce"
        private const val PLAN = "## Plan"
        private const val ENTRIES = "## Kayıtlar"
        private const val NOTES = "## Notlar"
        private val PLAN_HEAD = listOf("| Kalem | Tür | Tutar |", "|---|---|---|")
        private val ENTRY_HEAD = listOf("| Tarih | Tutar | Tür | Kategori | Açıklama | Ödeme |", "|---|---|---|---|---|---|")

        private fun template(ym: YearMonth) =
            "---\ntags: [$TAG]\nay: $ym\n---\n$PLAN\nAjan tarafından kurulur ve güncellenir.\n\n" +
                PLAN_HEAD.joinToString("\n") + "\n\n$ENTRIES\n" + ENTRY_HEAD.joinToString("\n") + "\n\n$NOTES\n"

        private fun cells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

        private fun clean(s: String) = s.replace('|', ' ').replace(Regex("\\s+"), " ").trim()

        private fun row(cells: List<String>) = cells.joinToString(" | ", "| ", " |") { clean(it) }

        private fun planCells(p: PlanRow) = row(listOf(p.name, p.kind.label, Money.format(p.amount)))

        private fun entryCells(e: Entry) = row(listOf(e.date.toString(), Money.format(e.amount), e.kind.label, e.category, e.note, e.method))

        internal fun parsePlan(line: String): PlanRow? {
            val c = cells(line)
            if (c.size < 3 || c[0].isEmpty()) return null
            val kind = Kind.parse(c[1]) ?: return null
            val amount = Money.parse(c[2]) ?: return null
            return PlanRow(c[0], kind, amount)
        }

        internal fun parseEntry(line: String): Entry? {
            val c = cells(line)
            if (c.size < 4) return null
            val date = runCatching { LocalDate.parse(c[0]) }.getOrNull() ?: return null
            val amount = Money.parse(c[1]) ?: return null
            val kind = Kind.parse(c[2]) ?: return null
            return Entry(date, amount, kind, c[3], c.getOrElse(4) { "" }, c.getOrElse(5) { "" })
        }

        /** Line range of the first table under [heading] (before the next `## `): header, separator, data rows. */
        private fun tableRange(
            lines: List<String>,
            heading: String,
        ): IntRange? {
            val h = lines.indexOfFirst { it.trim() == heading }
            if (h < 0) return null
            var i = h + 1
            while (i < lines.size && !lines[i].trimStart().startsWith("|")) {
                if (lines[i].startsWith("## ")) return null
                i++
            }
            if (i >= lines.size) return null
            var j = i
            while (j + 1 < lines.size && lines[j + 1].trimStart().startsWith("|")) j++
            return i..j
        }

        private fun tableRows(
            lines: List<String>,
            heading: String,
        ): List<String> = tableRange(lines, heading)?.let { r -> lines.subList(r.first, r.last + 1).drop(2) }.orEmpty()

        /**
         * Rewrites the table under [heading]: readable row slots take the new rows in order (a row that did not change keeps
         * its original text, extra columns and formatting included), unreadable rows stay where they were, leftover new
         * rows go at the end. The existing header stays. Adds the heading or the table when missing.
         */
        private fun <T> writeTable(
            text: String,
            heading: String,
            head: List<String>,
            items: List<T>,
            parse: (String) -> T?,
            render: (T) -> String,
        ): String {
            val rows = items.map(render)
            val lines = text.removeSuffix("\n").lines().toMutableList()
            val range = tableRange(lines, heading)
            if (range == null) {
                val h = lines.indexOfFirst { it.trim() == heading }
                if (h >= 0) {
                    lines.addAll(h + 1, head + rows)
                } else {
                    val notes = lines.indexOfFirst { it.trim() == NOTES }.let { if (it < 0) lines.size else it }
                    lines.addAll(notes, listOf(heading) + head + rows + "")
                }
                return lines.joinToString("\n") + "\n"
            }
            val old = lines.subList(range.first, range.last + 1)
            val header = old.take(2).takeIf { it.size == 2 } ?: head
            val pending = ArrayDeque(items)
            val merged =
                buildList {
                    for (line in old.drop(2)) {
                        val was = parse(line)
                        if (was == null) {
                            add(line)
                            continue
                        }
                        val next = pending.removeFirstOrNull() ?: continue
                        add(if (next == was) line else render(next))
                    }
                    addAll(pending.map(render))
                }
            return (lines.subList(0, range.first) + header + merged + lines.subList(range.last + 1, lines.size))
                .joinToString("\n") + "\n"
        }
    }
}
