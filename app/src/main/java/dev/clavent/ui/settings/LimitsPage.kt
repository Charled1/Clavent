package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.futures.rememberCash
import dev.clavent.ui.theme.Space

/** The day's most important limit in one line, for the settings home. */
@Composable
internal fun limitsLine(app: ClaventApp): String {
    val rules by app.futuresSettings.rules.collectAsState()
    return stringResource(R.string.limits_line, rememberCash().percent(rules.h4DailyLossPct))
}

/** Sınırlar: how far the agents may go, each limit said where it is set; the fine numbers stand behind Gelişmiş. */
@Composable
internal fun LimitsPage(app: ClaventApp) {
    val nav = LocalSettingsNav.current
    val rules by app.futuresSettings.rules.collectAsState()
    Column {
        MoneyText(stringResource(R.string.limits_said), Modifier.padding(bottom = Space.md))
        PlainDoor(
            stringResource(R.string.limits_futures),
            stringResource(R.string.limits_futures_text, rememberCash().percent(rules.h4DailyLossPct)),
        ) { nav.open(SettingsPage.FUTURES, part = SettingsPart.FUTURES_LIMITS) }
        PlainDoor(stringResource(R.string.limits_spend), stringResource(R.string.limits_spend_text)) {
            nav.open(SettingsPage.MODELS, part = SettingsPart.MODEL_SERVICES)
        }
        PlainDoor(stringResource(R.string.limits_social), stringResource(R.string.limits_social_text)) { nav.open(SettingsPage.ACCOUNTS) }
        PlainDoor(stringResource(R.string.limits_ask), stringResource(R.string.limits_ask_text)) { nav.open(SettingsPage.SECURITY) }
        PlainDoor(stringResource(R.string.limits_more), stringResource(R.string.limits_more_text), last = true) { nav.open(SettingsPage.AGENT_LIMITS) }
    }
}
