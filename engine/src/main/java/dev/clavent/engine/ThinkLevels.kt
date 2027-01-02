package dev.clavent.engine

/**
 * How long a model can be told to think: [ids] in the services' own words and order, empty
 * when there is nothing to choose; [usual] is what the model does when nobody says anything.
 */
data class ThinkLevels(val ids: List<String>, val usual: String? = null) {
    /** [effort] when this model has it; the engine leaves out any other one, so it is not shown as chosen either. */
    fun fitting(effort: String?): String = effort?.takeIf { it in ids }.orEmpty()

    /** The short thinking for a talk: "low" where the model has it; a model without it, or set even lower, keeps [effort]. */
    fun brief(effort: String?): String? = if (BRIEF in ids && (effort.isNullOrEmpty() || ids.indexOf(effort) > ids.indexOf(BRIEF))) BRIEF else effort

    companion object {
        private const val BRIEF = "low"

        /** What every model is offered; one that knows no such choice is simply asked without it. */
        val UNKNOWN = ThinkLevels(listOf("low", "medium", "high"))
    }
}
