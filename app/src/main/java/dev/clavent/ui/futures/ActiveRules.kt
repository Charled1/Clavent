package dev.clavent.ui.futures

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.Card
import dev.clavent.futures.FuturesCaps
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.FuturesSettings
import dev.clavent.futures.FuturesStore
import dev.clavent.futures.JournalEvent
import dev.clavent.futures.JournalLine
import dev.clavent.futures.Kind
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleKey
import dev.clavent.futures.RuleSet
import dev.clavent.futures.TradingDay
import dev.clavent.ui.settings.PlainFold
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.Tag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** ADR-0075: confirm a learned threshold card from Settings — loosening prompts inside the shared path,
 * tightening prompts here once, so every approval passes device confirmation exactly once. */
internal suspend fun approveThresholdFromSettings(
    card: Card.Threshold,
    settings: FuturesSettings,
    store: FuturesStore,
    activeContext: String?,
    activity: ComponentActivity?,
): Boolean {
    val loosening = card.contextId == activeContext && loosens(card, settings.rules.value.value(card.key))
    val confirmed =
        card.contextId == activeContext &&
            (
                loosening ||
                    activity?.let {
                        ConfirmGate.confirm(it, it.getString(R.string.futures_confirm_setting_change))
                    } == true
            )
    val applied =
        if (!confirmed || activity == null) {
            false
        } else {
            applyThresholdCard(card, settings, store, activeContext, activity, activity)
        }
    return applied
}

/** Rejects a learned threshold card from Settings the same way the Futures screen does (no re-offer). */
internal suspend fun rejectThresholdCard(
    card: Card.Threshold,
    store: FuturesStore,
    activeContext: String?,
) {
    if (card.contextId != activeContext) return
    withContext(Dispatchers.IO) {
        store.resolveCard(card.id, false)
        store.appendJournal(
            JournalLine(
                "rejected-${card.id}",
                System.currentTimeMillis(),
                JournalEvent.SYSTEM,
                Kind.REAL,
                "card-rejected:$activeContext:threshold:${card.key.name}",
                contextId = activeContext,
            ),
        )
    }
}

/** Proposals waiting for the user's approval; the whole block is hidden when nothing waits. */
@Composable
internal fun PendingApprovals(
    cards: List<Card>,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    if (cards.isEmpty()) return
    SubGroup(stringResource(R.string.futures_pending_title, cards.size)) {
        Column(
            Modifier.padding(horizontal = Space.lg, vertical = Space.xs),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            cards.forEach { card -> PendingCardRow(card, onApprove, onReject) }
        }
    }
}

private data class PendingTexts(
    val title: String,
    val values: String,
    val reason: String?,
    val evidence: String,
)

@Composable
private fun pendingCardTexts(
    card: Card,
    context: Context,
    locale: Locale,
): PendingTexts =
    when (card) {
        is Card.SettingChange ->
            PendingTexts(
                title = context.getString(settingTitleRes(card.setting)),
                values =
                    settingValueText(context, card.setting, card.oldValue) + " → " +
                        settingValueText(context, card.setting, card.newValue),
                reason = card.reason.ifBlank { null },
                evidence = settingEvidenceText(card, locale),
            )
        is Card.Threshold -> {
            val setting = FuturesSetting.fromRuleKey(card.key)
            PendingTexts(
                title = context.getString(ruleTitleRes(card.key)),
                values =
                    ruleValueText(setting, FuturesSetting.canonicalNumber(card.old), locale) + " → " +
                        ruleValueText(setting, FuturesSetting.canonicalNumber(card.new), locale),
                reason = thresholdCardStats(context, card),
                evidence = stringResource(R.string.futures_evidence_experiment, card.exp.trades),
            )
        }
        else -> PendingTexts("", "", null, "")
    }

@Composable
private fun PendingCardButtons(
    card: Card,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        CpButton(stringResource(R.string.futures_reject), { onReject(card) }, Modifier.weight(1f), primary = false)
        CpButton(stringResource(R.string.futures_approve), { onApprove(card) }, Modifier.weight(1f), icon = CpIcons.Fingerprint)
    }
}

@Composable
private fun PendingCardRow(
    card: Card,
    onApprove: (Card) -> Unit,
    onReject: (Card) -> Unit,
) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    val texts = pendingCardTexts(card, context, locale)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.md)
            .background(Cp.colors.bgModule)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(texts.title, style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        Text(texts.values, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
        texts.reason?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
        Tag(texts.evidence, tone = Cp.colors.accentText)
        PendingCardButtons(card, onApprove, onReject)
    }
}

@Composable
private fun settingEvidenceText(
    card: Card.SettingChange,
    locale: Locale,
): String {
    val from = card.evidenceFrom
    val to = card.evidenceTo
    return if (from != null && to != null) {
        stringResource(
            R.string.futures_evidence_chip,
            card.evidenceTrades,
            evidenceDateText(from, locale) + " – " + evidenceDateText(to, locale),
        )
    } else {
        stringResource(R.string.futures_evidence_trades, card.evidenceTrades)
    }
}

private data class ActiveRuleTexts(
    val name: String,
    val value: String,
    val who: String,
)

@Composable
private fun activeRuleTexts(
    row: RuleRow,
    rules: RuleSet,
    changes: List<RuleChange>,
    context: Context,
    locale: Locale,
): ActiveRuleTexts =
    when (row) {
        is RuleRow.Threshold -> {
            val setting = FuturesSetting.fromRuleKey(row.key)
            val raw = FuturesSetting.canonicalNumber(rules.value(row.key))
            ActiveRuleTexts(
                context.getString(activeRuleNameRes(row.key)),
                ruleValueText(setting, raw, locale),
                whoLineText(setting, raw, changes, locale),
            )
        }
        RuleRow.Leverage -> {
            val raw = rules.leverage.toString()
            ActiveRuleTexts(
                context.getString(R.string.futures_leverage),
                ruleValueText(FuturesSetting.LEVERAGE, raw, locale),
                whoLineText(FuturesSetting.LEVERAGE, raw, changes, locale),
            )
        }
        RuleRow.MarginMode -> {
            val raw = rules.marginMode
            ActiveRuleTexts(
                context.getString(R.string.futures_margin_mode),
                settingValueText(context, FuturesSetting.MARGIN_MODE, raw),
                whoLineText(FuturesSetting.MARGIN_MODE, raw, changes, locale),
            )
        }
        RuleRow.OpenPositions -> {
            val raw = rules.h1OpenPositions.toString()
            ActiveRuleTexts(
                context.getString(R.string.rule_name_h1),
                ruleValueText(FuturesSetting.OPEN_POSITION_LIMIT, raw, locale),
                whoLineText(FuturesSetting.OPEN_POSITION_LIMIT, raw, changes, locale),
            )
        }
        RuleRow.DailyLimit -> {
            val raw = rules.r8aTradesPerDay.toString()
            ActiveRuleTexts(
                context.getString(R.string.futures_daily_trade_limit),
                ruleValueText(FuturesSetting.DAILY_TRADE_LIMIT, raw, locale),
                whoLineText(FuturesSetting.DAILY_TRADE_LIMIT, raw, changes, locale),
            )
        }
        RuleRow.LossPause -> {
            val latest =
                listOfNotNull(
                    lastChangeFor(FuturesSetting.LOSS_COUNT, rules.r5Losses.toString(), changes),
                    lastChangeFor(FuturesSetting.LOSS_PAUSE_HOURS, rules.r5PauseHours.toString(), changes),
                ).maxByOrNull { it.at }
            ActiveRuleTexts(
                context.getString(R.string.rule_name_r5),
                context.getString(
                    R.string.rule_loss_pause_value,
                    rules.r5Losses.toString(),
                    rules.r5PauseHours.toString(),
                ),
                whoLineText(latest, locale),
            )
        }
    }

/** Read-only active rules under the four questions, each with who last set it (ADR-0075). */
@Composable
internal fun ActiveRules(
    rules: RuleSet,
    changes: List<RuleChange>,
) {
    val context = LocalContext.current
    val locale = context.resources.configuration.locales[0]
    Column {
        RULE_GROUPS.forEach { (group, rows) ->
            Text(
                stringResource(groupShortTitleRes(group)),
                Modifier.padding(start = Space.lg, top = Space.md, bottom = Space.xxs),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelTertiary,
            )
            rows.forEach { row ->
                val texts = activeRuleTexts(row, rules, changes, context, locale)
                ActiveRuleRow(texts.name, texts.value, texts.who)
            }
        }
    }
}

@Composable
private fun ActiveRuleRow(
    name: String,
    value: String,
    who: String,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        RowText(name, who, Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall, color = Cp.colors.accentText)
    }
}

@Composable
internal fun whoLineText(
    setting: FuturesSetting,
    currentRaw: String,
    changes: List<RuleChange>,
    locale: Locale,
): String = whoLineText(lastChangeFor(setting, currentRaw, changes), locale)

private fun groupShortTitleRes(group: RuleGroup): Int =
    when (group) {
        RuleGroup.ENTRY -> R.string.rule_group_entry_short
        RuleGroup.STOP_TARGET -> R.string.rule_group_stop_target_short
        RuleGroup.RISK -> R.string.rule_group_risk_short
        RuleGroup.LIMITS -> R.string.rule_group_limits_short
    }

private fun activeRuleNameRes(key: RuleKey): Int =
    when (key) {
        RuleKey.R9_BREAKEVEN_ROI, RuleKey.R9_BREAKEVEN_PRICE_PCT, RuleKey.R9_PARTIAL_ROI -> ruleTitleRes(key)
        else -> ruleNameRes(key.id) ?: ruleTitleRes(key)
    }

/** The hard caps that already exist in code; neither the agent nor an approved card may exceed them. */
@Composable
internal fun FixedLimits() {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val rows =
        listOf(
            stringResource(R.string.futures_cap_leverage, FuturesCaps.MAX_LEVERAGE),
            stringResource(R.string.futures_cap_r2, ruleValueText(FuturesSetting.R2, "100", locale)),
            stringResource(
                R.string.futures_cap_h3,
                percentText(FuturesCaps.MAX_H3_MARGIN_PCT, locale),
            ),
            stringResource(
                R.string.futures_cap_h4,
                percentText(FuturesCaps.MAX_H4_DAILY_LOSS_PCT, locale),
            ),
            stringResource(R.string.futures_cap_margin_modes),
            stringResource(R.string.futures_cap_floors),
            stringResource(R.string.futures_cap_real_order_approval),
        )
    PlainFold(stringResource(R.string.futures_fixed_limits), last = true) { rows.forEach { text -> FixedCapRow(text) } }
}

@Composable
private fun FixedCapRow(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(CpIcons.Lock, null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchedCoins(watchlist: List<String>) {
    FlowRow(
        Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        watchlist.forEach { symbol -> Tag(symbol.removeSuffix("USDT")) }
    }
}

/** The newest decisions with their reason, their result so far and a one-tap way back (ADR-0079). */
@Composable
internal fun HistorySection(
    changes: List<RuleChangeView>,
    onUndo: (RuleChange) -> Unit,
) {
    Group(stringResource(R.string.rule_history_title), footer = stringResource(R.string.rule_history_note)) {
        if (changes.isEmpty()) {
            CardNote(stringResource(R.string.futures_history_empty))
        } else {
            changes.forEach { view -> RuleChangeRow(view) { onUndo(view.change) } }
        }
    }
}

internal fun timeText(at: Long): String =
    Instant.ofEpochMilli(at).atZone(TradingDay.ZONE)
        .format(DateTimeFormatter.ofPattern("dd.MM HH:mm"))

internal const val HISTORY_ROW_LIMIT = 20
internal const val REAL_URL = "https://fapi.binance.com"
internal const val DEMO_URL = "https://demo-fapi.binance.com"
