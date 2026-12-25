package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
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
        fun parse(s: String): Kind? = SuggestionRules.fold(s.trim()).let { f -> entries.firstOrNull { SuggestionRules.fold(it.label) == f } }
    }
}

data class PlanRow(val name: String, val kind: Kind, val amount: Long)

/** [id] is the store row (0 = not stored yet); [source] where the record came from. */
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

data class Month(val ym: YearMonth, val plan: List<PlanRow>, val entries: List<Entry>)
