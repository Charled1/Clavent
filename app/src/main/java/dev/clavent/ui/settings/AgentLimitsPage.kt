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
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.Space

/**
 * Adımlar ve yineleme: work has no limit of steps, time or repeats, and this page says so. What repeats is shown in the
 * chat and in the record, and Durdur ends it. The one number left closes a page nobody uses.
 */
@Composable
fun AgentLimitsPage(app: ClaventApp) {
    val idle by app.settings.browserIdleMinutes.collectAsState()
    AgentLimitsContent(idle, app.settings::setBrowserIdleMinutes)
}

@Composable
internal fun AgentLimitsContent(
    browserIdle: Int,
    onBrowserIdle: (Int) -> Unit,
) {
    Column {
        MoneyText(stringResource(R.string.steps_free), Modifier.padding(bottom = Space.lg))
        MoneyText(stringResource(R.string.steps_shown), Modifier.padding(bottom = Space.lg))
        MoneyText(stringResource(R.string.steps_cost), Modifier.padding(bottom = Space.lg))
        PlainSlider(
            stringResource(R.string.agent_limit_browser_idle),
            browserIdle,
            AppSettings.BROWSER_IDLE_RANGE,
            detail = stringResource(R.string.agent_limit_browser_idle_desc),
            last = true,
            onValue = onBrowserIdle,
        )
    }
}
