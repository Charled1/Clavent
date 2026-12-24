package dev.clavent.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.setup.SetupAction
import dev.clavent.setup.SetupStep
import dev.clavent.setup.SetupView
import dev.clavent.setup.StepState
import dev.clavent.ui.settings.LinkLine
import dev.clavent.ui.settings.LinkState
import dev.clavent.ui.settings.LinksDrawing
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

/**
 * İlk kurulum (maketler-8): the drawing of the connections page, being made. Each step ties one more way; the open one
 * stands under it with what to do ([step]).
 */
@Composable
internal fun SetupPageView(
    view: SetupView,
    modelName: String?,
    onStep: (SetupStep) -> Unit,
    onPrimary: () -> Unit,
    step: @Composable ColumnScope.(SetupStep) -> Unit,
) {
    val open = view.open
    Column {
        MoneyHeadline(stringResource(setupSentence(view)))
        MoneyText(stringResource(R.string.setup_say_progress, view.total, view.doneCount))
        LinksDrawing(
            view.steps.map { LinkLine(stringResource(wayName(it.step)), wayDetail(it, modelName), linkState(it)) },
            Modifier.padding(vertical = Space.lg),
        ) { i -> view.steps[i].takeIf { !it.done }?.let { onStep(it.step) } }
        if (open != null) {
            Text(
                stringResource(titleRes(open)),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = Cp.colors.labelPrimary,
            )
            Text(
                stringResource(descRes(open)),
                Modifier.padding(top = Space.xs, bottom = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelSecondary,
            )
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) { step(open) }
        }
        when (view.primary) {
            SetupAction.START_CHAT -> CpButton(stringResource(R.string.setup_start_chat), onPrimary, Modifier.padding(top = Space.lg))
            SetupAction.FINISH -> MoneyGo(stringResource(R.string.setup_say_enough), Modifier.padding(top = Space.md), Cp.colors.labelSecondary, onPrimary)
            SetupAction.CONTINUE -> MoneyGo(stringResource(R.string.setup_say_skip), Modifier.padding(top = Space.md), Cp.colors.labelSecondary, onPrimary)
        }
        MoneyNote(stringResource(R.string.setup_say_note), Modifier.padding(vertical = Space.md))
    }
}

/** What the page opens with: how far it got, and what comes now. */
internal fun setupSentence(view: SetupView): Int {
    val thinks = view.steps.any { it.step == SetupStep.MODEL && it.done }
    return when (view.open) {
        null -> if (view.allDone) R.string.setup_say_ready else R.string.setup_say_later
        SetupStep.MODEL -> R.string.setup_say_model
        SetupStep.SHIZUKU -> if (thinks) R.string.setup_say_shizuku else R.string.setup_say_shizuku_only
        SetupStep.BACKGROUND -> R.string.setup_say_background
    }
}

internal fun linkState(s: StepState): LinkState =
    when {
        s.done -> LinkState.WORKS
        s.open -> LinkState.NOW
        else -> LinkState.LATER
    }

private fun wayName(step: SetupStep): Int =
    when (step) {
        SetupStep.MODEL -> R.string.links_think
        SetupStep.SHIZUKU -> R.string.setup_way_phone
        SetupStep.BACKGROUND -> R.string.links_live
    }

@Composable
private fun wayDetail(
    s: StepState,
    modelName: String?,
): String {
    if (s.done) {
        return when (s.step) {
            SetupStep.MODEL -> modelName?.let { stringResource(R.string.setup_way_model, it) } ?: stringResource(R.string.setup_way_model_done)
            SetupStep.SHIZUKU -> stringResource(R.string.settings_privileged_backend_shizuku)
            SetupStep.BACKGROUND -> stringResource(R.string.links_state_live_on)
        }
    }
    val what =
        stringResource(
            when (s.step) {
                SetupStep.MODEL -> R.string.setup_step_model
                SetupStep.SHIZUKU -> R.string.setup_step_shizuku
                SetupStep.BACKGROUND -> R.string.setup_way_battery
            },
        )
    return stringResource(
        when {
            s.open -> R.string.setup_way_now
            s.skipped -> R.string.setup_way_skipped
            else -> R.string.setup_way_later
        },
        what,
    )
}
