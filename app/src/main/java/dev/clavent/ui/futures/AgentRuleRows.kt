package dev.clavent.ui.futures

import dev.clavent.futures.Card
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.RuleChange
import dev.clavent.futures.TradingDay
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

/** Who last set an active rule: the agent (on its own, or with an approval before ADR-0079), the user, or nobody. */
enum class WhoKind { AGENT, AGENT_APPROVED, USER, DEFAULT }

/** A percent value the way the locale reads it: "%5" in Turkish, "5%" in English. */
internal fun percentText(
    value: Double,
    locale: Locale,
): String {
    val number = localizeNumber(fmtValue(value), locale)
    return if (locale.language == "tr") "%$number" else "$number%"
}

private const val PER_MILLE = 1000.0

private val PERCENT_SETTINGS =
    setOf(
        FuturesSetting.R1,
        FuturesSetting.R2,
        FuturesSetting.R6,
        FuturesSetting.R9_BREAKEVEN_ROI,
        FuturesSetting.R9_BREAKEVEN_PRICE_PCT,
        FuturesSetting.R9_PARTIAL_ROI,
        FuturesSetting.DAILY_LOSS,
        FuturesSetting.DRAWDOWN,
    )

private val MULTIPLIER_SETTINGS = setOf(FuturesSetting.R4, FuturesSetting.R7B)

private fun isWickPerMille(
    setting: FuturesSetting,
    value: Double?,
): Boolean = setting == FuturesSetting.R7A && value != null && value != 0.0 && abs(value) < 1.0

/**
 * An active rule's current value as shown on the settings page: localized decimals, a percent sign where the
 * threshold is a percent, ‰ for the wick margin (0.002 reads "‰2"), × for leverage and multipliers.
 */
internal fun ruleValueText(
    setting: FuturesSetting,
    raw: String,
    locale: Locale,
): String {
    val value = raw.toDoubleOrNull()
    val number = { v: Double -> localizeNumber(fmtValue(v), locale) }
    val wickPerMille = isWickPerMille(setting, value)
    return when {
        setting == FuturesSetting.MARGIN_MODE -> raw
        wickPerMille -> "‰" + number(value!! * PER_MILLE)
        setting in PERCENT_SETTINGS -> value?.let { percentText(it, locale) } ?: raw
        setting in MULTIPLIER_SETTINGS -> "×" + (value?.let(number) ?: raw)
        setting == FuturesSetting.LEVERAGE || setting == FuturesSetting.LEVERAGE_CEILING -> (value?.let(number) ?: raw) + "×"
        else -> value?.let(number) ?: raw
    }
}

/** The newest non-rejected change that set [setting] to [currentRaw]; null when the default still stands. */
internal fun lastChangeFor(
    setting: FuturesSetting,
    currentRaw: String,
    changes: List<RuleChange>,
): RuleChange? =
    changes.firstOrNull { change ->
        !change.rejected &&
            FuturesSetting.fromHistory(change.key, change.ruleKey) == setting &&
            changeSetValue(change, setting) == currentRaw
    }

private fun changeSetValue(
    change: RuleChange,
    setting: FuturesSetting,
): String? =
    if (setting.kind == FuturesSetting.Kind.TEXT) {
        change.newText
    } else {
        change.new?.let(FuturesSetting.Companion::canonicalNumber)
    }

/** Who a change belongs to, for the small grey line under an active rule. */
internal fun whoKindOf(change: RuleChange?): WhoKind =
    when {
        change == null -> WhoKind.DEFAULT
        change.by.startsWith("user") -> WhoKind.USER
        change.approval != null -> WhoKind.AGENT_APPROVED
        else -> WhoKind.AGENT
    }

/** "14 Ara 21:10" in the given locale (Istanbul day), the timeline date. */
internal fun historyDateText(
    at: Long,
    locale: Locale,
): String =
    Instant.ofEpochMilli(at).atZone(TradingDay.ZONE)
        .format(DateTimeFormatter.ofPattern("d MMM HH:mm", locale))

/** "12 Ara" in the given locale, one end of an evidence span. */
internal fun evidenceDateText(
    at: Long,
    locale: Locale,
): String =
    Instant.ofEpochMilli(at).atZone(TradingDay.ZONE)
        .format(DateTimeFormatter.ofPattern("d MMM", locale))

/** The cards waiting for approval on the settings page: agent settings and learned thresholds of this account. */
internal fun pendingSettingCards(
    cards: List<Card>,
    contextId: String?,
): List<Card> =
    cards.filter { card ->
        card.contextId == contextId && (card is Card.SettingChange || card is Card.Threshold)
    }
