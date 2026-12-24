package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleSet
import dev.clavent.futures.WalletRead
import dev.clavent.ui.settings.AskChoice
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.settings.PageSaid
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainState
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.settings.said
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/** What the Vadeli settings say; the money is null while the exchange has not answered. */
internal data class OwnView(
    val demo: Boolean,
    val auto: Boolean,
    val scanning: Boolean,
    val rules: RuleSet,
    val realKey: Boolean,
    val demoKey: Boolean,
    /** What the exchange says about the chosen account; null while it is asked. */
    val wallet: WalletRead?,
    val equity: Double?,
    /** The most the account ever held: the fall is measured from there. */
    val peak: Double?,
    /** Real trades open now. */
    val open: Int,
    /** Rule changes that wait for the user's answer. */
    val waiting: Int,
    val changes: List<RuleChange>,
    /** The way to the real account is being checked, or why it stayed closed. */
    val switching: String?,
    /** What the brake did. */
    val stopped: String?,
    val busy: Boolean,
) {
    val hasKey: Boolean get() = if (demo) demoKey else realKey
}

internal class OwnActions(
    val auto: (Boolean) -> Unit,
    val real: (Boolean) -> Unit,
    val scan: (Boolean) -> Unit,
    val limit: (FuturesSetting, Double) -> Unit,
    val stopAll: () -> Unit,
    val part: (SettingsPart) -> Unit,
)

/** The word of the sentence that was tapped. */
private enum class OwnWord { ACCOUNT, AUTO, DAY }

/**
 * Vadeli ayarı (maketler-13): which account, who opens a trade and how much a day may cost in one sentence; what needs the
 * user, the three doors behind it, and the brake.
 */
@Composable
internal fun OwnHome(
    view: OwnView,
    act: OwnActions,
) {
    var word by rememberSaveable { mutableStateOf<OwnWord?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth()) {
        PageSaid(
            listOf(
                said(stringResource(R.string.vd_say_account), stringResource(if (view.demo) R.string.vd_word_demo else R.string.vd_word_real)) { word = OwnWord.ACCOUNT },
                said(stringResource(R.string.vd_say_auto), stringResource(if (view.auto) R.string.vd_word_auto else R.string.vd_word_ask)) { word = OwnWord.AUTO },
                said(stringResource(R.string.vd_say_day), rememberCash().percent(view.rules.h4DailyLossPct)) { word = OwnWord.DAY },
            ),
        )
        if (view.waiting > 0) {
            PlainState(
                pluralStringResource(R.plurals.vd_rules_waiting, view.waiting, view.waiting),
                stringResource(R.string.vd_rules_waiting_text),
                warn = true,
                action = stringResource(R.string.vd_look),
            ) { act.part(SettingsPart.FUTURES_RULES) }
        }
        if (!view.scanning) {
            PlainState(stringResource(R.string.vd_scan_off), stringResource(R.string.vd_scan_off_text), warn = true, action = stringResource(R.string.vd_scan_start)) { act.scan(true) }
        }
        keysRow(view).let { (text, warn) ->
            if (warn) {
                PlainState(stringResource(R.string.vd_part_keys), text, warn = true, action = stringResource(R.string.vd_mend)) { act.part(SettingsPart.FUTURES_KEYS) }
            } else {
                PlainDoor(stringResource(R.string.vd_part_keys), text) { act.part(SettingsPart.FUTURES_KEYS) }
            }
        }
        PlainDoor(stringResource(R.string.vd_part_limits)) { act.part(SettingsPart.FUTURES_LIMITS) }
        val last = view.changes.maxOfOrNull { it.at }
        PlainDoor(
            stringResource(R.string.vd_part_rules),
            last?.let { stringResource(R.string.vd_rules_last, historyDateText(it, locale)) } ?: stringResource(R.string.vd_rules_none),
            last = true,
        ) { act.part(SettingsPart.FUTURES_RULES) }
        Brake(view, act)
    }
    val close = { word = null }
    when (word) {
        OwnWord.ACCOUNT -> AskSheet(stringResource(R.string.vd_ask_account), close) { AccountWays(view, act.real) }
        OwnWord.AUTO ->
            AskSheet(stringResource(R.string.vd_ask_auto), close) {
                AutoWays(view) {
                    close()
                    act.auto(it)
                }
            }
        OwnWord.DAY -> LimitSheet(LossLimit.DAILY, view, close, act.limit)
        null -> Unit
    }
}

/** How the key of the account in use stands, and whether it needs the user. */
@Composable
private fun keysRow(view: OwnView): Pair<String, Boolean> =
    when {
        !view.hasKey -> stringResource(if (view.demo) R.string.vd_keys_none_demo else R.string.vd_keys_none_real) to true
        view.wallet is WalletRead.Refused -> stringResource(R.string.vd_keys_refused) to true
        view.wallet is WalletRead.Ok -> stringResource(R.string.vd_keys_ok) to false
        else -> stringResource(R.string.vd_keys_saved) to false
    }

@Composable
internal fun AccountWays(
    view: OwnView,
    onReal: (Boolean) -> Unit,
) {
    val key = @Composable { saved: Boolean -> stringResource(if (saved) R.string.vd_key_saved else R.string.vd_key_none) }
    AskChoice(stringResource(R.string.vd_account_real), key(view.realKey), !view.demo, enabled = !view.busy) { onReal(true) }
    AskChoice(stringResource(R.string.vd_account_demo), key(view.demoKey), view.demo, last = true, enabled = !view.busy) { onReal(false) }
    view.switching?.let { MoneyText(it, Modifier.padding(top = Space.sm)) }
    MoneyNote(stringResource(R.string.vd_ask_account_note))
}

@Composable
internal fun AutoWays(
    view: OwnView,
    onAuto: (Boolean) -> Unit,
) {
    AskChoice(stringResource(R.string.vd_auto_self), stringResource(R.string.vd_auto_self_text), view.auto, enabled = !view.busy) { onAuto(true) }
    AskChoice(stringResource(R.string.vd_auto_ask), stringResource(R.string.vd_auto_ask_text), !view.auto, last = true, enabled = !view.busy) { onAuto(false) }
}

/** Öteki sınırlar: what the account may lose, one line each; a tap asks about that one alone. [fixed]: the caps nobody moves. */
@Composable
internal fun OwnLimits(
    view: OwnView,
    act: OwnActions,
    fixed: @Composable () -> Unit,
) {
    var asked by rememberSaveable { mutableStateOf<LossLimit?>(null) }
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth()) {
        LossLimit.entries.forEach { limit ->
            val raw = limit.setting.currentValue(view.rules, 0, 0, 0)
            val title = stringResource(settingTitleRes(limit.setting))
            Column(Modifier.searchAnchor(title)) {
                MoneyLine(title, whoLineText(lastChangeFor(limit.setting, raw, view.changes), locale), settingValueText(context, limit.setting, raw), onClick = { asked = limit })
            }
        }
        fixed()
    }
    asked?.let { LimitSheet(it, view, { asked = null }, act.limit) }
}

/** Two taps, so a pocket cannot do it and a hurry still can. Never disabled: a hanging order must not hold it back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Brake(
    view: OwnView,
    act: OwnActions,
) {
    var asked by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (asked) {
            MoneyText(
                listOfNotNull(
                    stringResource(R.string.vd_brake_sure_text),
                    if (view.open > 0) pluralStringResource(R.plurals.vd_brake_open, view.open, view.open) else null,
                ).joinToString(" "),
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(
                stringResource(if (asked) R.string.vd_brake_yes else R.string.futures_emergency),
                {
                    if (asked) act.stopAll()
                    asked = !asked
                },
                primary = asked,
                danger = true,
            )
            if (asked) CpButton(stringResource(R.string.vd_cancel), { asked = false }, primary = false)
        }
        view.stopped?.let { MoneyNote(it) }
    }
}
