package dev.clavent.health

import dev.clavent.tools.screen.OcrLine
import kotlin.math.abs

/**
 * ADR-0045 slice 3: turns the text OCR read from a lab sheet into rows for the user to confirm. It only reads what is
 * written; a row with no unit or range is marked unsure (yellow on the screen). Headers and other lines are skipped.
 */
object LabParse {
    private const val NUM = """\d+(?:[.,]\d+)?"""
    private val NUMERIC =
        Regex(
            """^((?:\d+\.\s*)?\p{L}[\p{L}\p{N} ()./%'-]*?)\s+([<>]?$NUM)\s*([\p{L}µμ%][\p{L}\p{N}µμ/%^.*]*)?\s*((?:[<>≤≥]=?\s*$NUM)|(?:$NUM\s*[-–]\s*$NUM))?\s*$""",
        )
    private const val WORDS = "negatif|pozitif|negative|positive|non-reaktif|reaktif|nonreactive|reactive"
    private val WORD = Regex("""^(\p{L}[\p{L}\p{N} ()./%'-]*?)\s+($WORDS)(?:\s+($WORDS))?\s*$""", RegexOption.IGNORE_CASE)

    /** OCR gives a table's cells as separate pieces; pieces whose centers are within [tolerance] px form one row. */
    fun joinRows(
        pieces: List<OcrLine>,
        tolerance: Int = 15,
    ): String {
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (p in pieces.filter { it.text.isNotBlank() }.sortedBy { it.centerY }) {
            val row = rows.lastOrNull()?.takeIf { r -> abs(r.map { it.centerY }.average() - p.centerY) <= tolerance }
            if (row == null) rows += mutableListOf(p) else row += p
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.centerX }.joinToString(" ") { it.text.trim() } }
    }

    fun rows(text: String): List<LabRow> = text.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.mapNotNull(::row)

    private fun row(line: String): LabRow? {
        WORD.matchEntire(line)?.let { m ->
            val (name, v, ref) = m.destructured
            return LabRow(name.trim(), v, "", ref, unsure = false)
        }
        val m = NUMERIC.matchEntire(line) ?: return null
        val (name, v, unit, ref) = m.destructured
        val range = ref.replace(" ", "").replace(',', '.').replace('–', '-').replace("≤", "<=").replace("≥", ">=")
        return LabRow(name.trim(), v.replace(',', '.'), unit(unit), range, unsure = unit.isEmpty() || range.isEmpty())
    }

    // OCR reads "/" as l, I or 1 and "L" as l, I or "."; only these shapes of well-known units are rewritten.
    private const val SLASH = "[/lI1|]"
    private const val ELL = "[lLI1i|.]"
    private val UNITS =
        listOf(
            Regex("^mg$SLASH?d$ELL?\\.?$", RegexOption.IGNORE_CASE) to "mg/dL",
            Regex("^g$SLASH?d$ELL?\\.?$", RegexOption.IGNORE_CASE) to "g/dL",
            Regex("^m[il1|]u$SLASH$ELL$", RegexOption.IGNORE_CASE) to "mIU/L",
            Regex("^[µμu][il1|]u${SLASH}m$ELL$", RegexOption.IGNORE_CASE) to "µIU/mL",
            Regex("^[il1|]u${SLASH}m$ELL$", RegexOption.IGNORE_CASE) to "IU/mL",
            Regex("^ng${SLASH}m$ELL$", RegexOption.IGNORE_CASE) to "ng/mL",
            Regex("^pg${SLASH}m$ELL$", RegexOption.IGNORE_CASE) to "pg/mL",
        )

    /** A unit as written, with the common OCR misreads of well-known units put right. */
    fun unit(raw: String): String = UNITS.firstOrNull { it.first.matches(raw) }?.second ?: raw

    /** The numbers of "70-100", "<130", ">5"; null for a word range. */
    fun range(text: String): Pair<Double?, Double?>? {
        val t = text.replace(" ", "").replace(',', '.').replace('–', '-')
        Regex("""^(\d+(?:\.\d+)?)-(\d+(?:\.\d+)?)$""").matchEntire(t)?.let { return it.groupValues[1].toDouble() to it.groupValues[2].toDouble() }
        Regex("""^<=?(\d+(?:\.\d+)?)$""").matchEntire(t)?.let { return null to it.groupValues[1].toDouble() }
        Regex("""^>=?(\d+(?:\.\d+)?)$""").matchEntire(t)?.let { return it.groupValues[1].toDouble() to null }
        return null
    }

    /** The number of a value text; null for words or "<5" style values. */
    fun value(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

    /** A confirmed row as a stored result. */
    fun result(
        row: LabRow,
        takenAt: Long,
        source: String,
    ): LabResult {
        val r = range(row.rangeText)
        return LabResult(
            takenAt = takenAt,
            test = row.test.trim(),
            valueText = row.valueText.trim(),
            value = value(row.valueText),
            unit = row.unit.trim(),
            low = r?.first,
            high = r?.second,
            rangeText = row.rangeText.trim(),
            source = source,
        )
    }
}
