package dev.clavent.ui.chat

/** Today's money in a sentence: what is left of the day, or by how much the day's limit was passed. */
object DayLine {
    fun budgetPart(value: String): Pair<Int, String> {
        val overspent = value.startsWith("−") || value.startsWith("-")
        val label = if (overspent) dev.clavent.R.string.cl_exceeded else dev.clavent.R.string.day_budget
        return label to value.trimStart('−', '-')
    }
}
