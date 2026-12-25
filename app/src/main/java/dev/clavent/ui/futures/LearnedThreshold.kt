package dev.clavent.ui.futures

import android.content.Context
import androidx.activity.ComponentActivity
import dev.clavent.R
import dev.clavent.futures.Card
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.FuturesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** True when applying [card] would loosen its rule (the user confirms it on the device first). */
internal fun loosens(
    card: Card.Threshold,
    current: Double,
): Boolean {
    if (card.new == current) return false
    val tighter = if (card.key.tightenIsLower) card.new < current else card.new > current
    return !tighter
}

/** "Learned suggestion: Minimum net reward/risk 2.5 → 1.5". */
internal fun thresholdCardTitle(
    context: Context,
    card: Card.Threshold,
): String = context.getString(R.string.futures_card_threshold_learned, context.getString(ruleTitleRes(card.key)), fmtValue(card.old), fmtValue(card.new))

/** "34 experiments, avg 0.40R (normal 0.20R)". */
internal fun thresholdCardStats(
    context: Context,
    card: Card.Threshold,
): String {
    val locale = context.resources.configuration.locales[0]
    val r = { v: Double -> localizeNumber(String.format(Locale.ROOT, "%.2f", v), locale) }
    return context.getString(R.string.futures_card_threshold_stats, card.exp.trades.toString(), r(card.exp.avgR), r(card.normal.avgR))
}

/**
 * Applies a learned threshold card (user decision 2026-11-29): tightening directly, loosening after device confirmation.
 * Returns false when the card belongs to another account, the user cancels, or the card was already used.
 */
internal suspend fun applyThresholdCard(
    card: Card.Threshold,
    settings: FuturesSettings,
    store: FuturesStore,
    activeContext: String?,
    activity: ComponentActivity?,
    context: Context,
): Boolean {
    if (card.contextId != activeContext) return false
    val loosening = loosens(card, settings.rules.value.value(card.key))
    if (loosening) {
        val confirmed =
            activity?.let {
                ConfirmGate.confirm(it, context.getString(R.string.futures_confirm_learned), thresholdCardTitle(context, card))
            } == true
        if (!confirmed) return false
    }
    return withContext(Dispatchers.IO) {
        val claimed = store.takeCard(card.id) as? Card.Threshold ?: return@withContext false
        runCatching { settings.applyLearned(claimed.key, claimed.new, confirmed = loosening) }.isSuccess
    }
}
