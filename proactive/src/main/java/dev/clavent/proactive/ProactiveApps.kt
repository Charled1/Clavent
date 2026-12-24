package dev.clavent.proactive

import dev.clavent.assistant.SuggestionRules
import dev.clavent.tools.notify.NotificationEntry

/** One row of the consent sheet's app list: [suggested] is our pre-tick estimate, the user decides. */
data class AppChoice(
    val pkg: String,
    val label: String,
    val suggested: Boolean,
)

/** E6 (spec 2026-11-28-proactive-consent-design): which apps' notifications Proactive may read. */
object ProactiveApps {
    /**
     * Apps that posted since [since], our own excepted. Pre-ticked: chat apps, dialers, and apps whose notifications matched
     * the bill or campaign rule. Pre-ticked first, then by label.
     */
    fun suggest(
        entries: List<NotificationEntry>,
        since: Long,
        own: String,
        label: (String) -> String?,
    ): List<AppChoice> =
        entries.filter { it.postTime >= since && it.packageName != own && it.packageName.isNotBlank() }
            .groupBy { it.packageName }
            .map { (pkg, list) ->
                val likely =
                    pkg in Detectors.UNREAD_PACKAGES || pkg in SuggestionRules.DIALER_PACKAGES ||
                        list.any { SuggestionRules.isBill(it.title, it.text) || SuggestionRules.isCampaign(it.title, it.text) }
                AppChoice(pkg, label(pkg) ?: pkg, likely)
            }.sortedWith(compareBy<AppChoice>({ !it.suggested }, { it.label.lowercase() }))

    /** Whether a candidate from [pkg] may become a card; nothing passes until the user chose apps. */
    fun allowed(
        pkg: String?,
        selected: Set<String>,
    ): Boolean = pkg != null && pkg in selected
}
