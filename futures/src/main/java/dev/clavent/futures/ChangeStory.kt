package dev.clavent.futures

/** What trades made under the value a change replaced, and under the one it set: results in units of risk. */
class ChangeStory(
    val before: List<Double>,
    val after: List<Double>,
) {
    /** How sure it is that things got better; null while either side has too few trades. */
    val better: Double? get() = Luck.better(before, after)

    companion object {
        /** More trades than this say little about the market of the change. */
        private const val WINDOW = 60

        /** Closed real and virtual trades of this account that the gate let through, one per decision, newest [WINDOW] each. */
        fun of(
            change: RuleChange,
            changes: List<RuleChange>,
            positions: List<Position>,
            contextId: String?,
        ): ChangeStory {
            val same = changes.filter { !it.rejected && name(it) == name(change) }
            val from = same.filter { it.at < change.at }.maxOfOrNull { it.at } ?: Long.MIN_VALUE
            val until = same.filter { it.at > change.at }.minOfOrNull { it.at } ?: Long.MAX_VALUE
            val trades =
                Stats.decisions(positions.filter { it.contextId == contextId && !it.ruleBlocked && it.experiment == null })
                    .sortedBy { it.openedAt }

            fun results(window: (Long) -> Boolean) = trades.filter { window(it.openedAt) }.mapNotNull { it.r }.takeLast(WINDOW)
            return ChangeStory(results { it in from until change.at }, results { it in change.at until until })
        }

        private fun name(change: RuleChange): String =
            FuturesSetting.fromHistory(change.key, change.ruleKey)?.name ?: change.key
    }
}
