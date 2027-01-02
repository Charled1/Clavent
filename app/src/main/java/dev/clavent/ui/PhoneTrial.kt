package dev.clavent.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.AssistRole
import dev.clavent.budget.ui.MoneySection
import dev.clavent.quick.ClaventWidget
import dev.clavent.tools.screen.ChainScore
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.SettingsPage

/** One thing only a real phone can show: whether it is set up here, and where it is set up. */
internal data class TrialLine(
    val title: Int,
    val state: String,
    val page: SettingsPage,
)

/** What is switched on says only that it can be tried; the touches are the one thing the phone counts itself. */
@Composable
internal fun PhoneTrial(
    app: ClaventApp,
    resumed: Int,
) {
    val context = LocalContext.current
    val wake by app.settings.wakeWord.collectAsState()
    val accounts by app.social.accounts.collectAsState()
    val plan by app.chatGpt.state.collectAsState()
    val score by app.chainLedger.score.collectAsState()
    LaunchedEffect(Unit) { app.chatGpt.look() }
    val overlay = remember(resumed) { app.bubble.enabled && app.bubble.canShow() }
    val assistant = remember(resumed) { AssistRole.read(context).first == AssistRole.State.CLAVENT }
    val widget = remember(resumed) { widgetPlaced(context) }
    val ready = stringResource(R.string.phone_trial_ready)
    val not = stringResource(R.string.phone_trial_not)
    val names = accounts.filterValues { it.name != null }.keys.joinToString(", ") { it.title }
    val chain = remember(resumed) { app.decisions.chainOn() }
    PhoneTrialView(
        listOf(
            TrialLine(R.string.phone_trial_bubble, if (overlay) ready else not, SettingsPage.TELL),
            TrialLine(R.string.phone_trial_widget, if (widget) ready else stringResource(R.string.phone_trial_widget_how), SettingsPage.APPEARANCE),
            TrialLine(R.string.phone_trial_assistant, if (assistant) ready else not, SettingsPage.CONVERSATION),
            TrialLine(R.string.phone_trial_wake, if (wake) ready else not, SettingsPage.CONVERSATION),
            TrialLine(R.string.phone_trial_accounts, names.ifEmpty { not }, SettingsPage.ACCOUNTS),
            TrialLine(R.string.phone_trial_chatgpt, if (plan.email != null) ready else not, SettingsPage.ACCOUNTS),
            TrialLine(R.string.phone_trial_chain, chainWords(chain, score), SettingsPage.DECISION),
        ),
    )
}

@Composable
internal fun PhoneTrialView(lines: List<TrialLine>) {
    val open = LocalOpenSettingsPage.current
    MoneySection(stringResource(R.string.phone_trial_title), stringResource(R.string.phone_trial_text)) {
        Column { lines.forEachIndexed { i, l -> PlainDoor(stringResource(l.title), l.state, last = i == lines.lastIndex) { open(l.page) } } }
    }
}

@Composable
private fun chainWords(
    on: Boolean,
    score: ChainScore,
): String =
    when {
        !on -> stringResource(R.string.phone_trial_not)
        score.touches == 0 -> stringResource(R.string.phone_trial_ready)
        else -> stringResource(R.string.phone_trial_chain_count, score.touches, ChainScore.TOUCHES, score.wrong)
    }

private fun widgetPlaced(context: Context): Boolean =
    runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, ClaventWidget::class.java)).isNotEmpty() }.getOrDefault(false)
