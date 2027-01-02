package dev.clavent.ui.chat

import dev.clavent.R
import dev.clavent.budget.Money

/** Today's money in a sentence: what is left of the day, or by how much the day's limit was passed. */
object DayLine {
    fun budgetPart(value: String): Pair<Int, String> {
        val overspent = value.startsWith("−") || value.startsWith("-")
        val label = if (overspent) R.string.cl_exceeded else R.string.day_budget
        return label to value.trimStart('−', '-') + "\u00A0" + Money.unit
    }
}
