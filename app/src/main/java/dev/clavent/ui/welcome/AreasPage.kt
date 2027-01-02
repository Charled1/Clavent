package dev.clavent.ui.welcome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.engine.StartArea
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private const val WIDE_TEXT = 1.3f

internal fun areaText(area: StartArea): Int =
    when (area) {
        StartArea.BUDGET -> R.string.nav_budget
        StartArea.MORNING -> R.string.start_morning
        StartArea.MAIL -> R.string.start_mail
        StartArea.CALENDAR -> R.string.home_card_calendar
        StartArea.HEALTH -> R.string.settings_health
        StartArea.SOCIAL -> R.string.start_social
        StartArea.INVEST -> R.string.nav_invest
        StartArea.FUTURES -> R.string.nav_futures
    }

/** "Neyle başlayalım?": the areas that come first, and in the same breath what is never done without asking. */
@Composable
internal fun AreasPage(
    picked: Set<StartArea>,
    onPick: (StartArea) -> Unit,
    onNext: () -> Unit,
) = WelcomePage(
    stringResource(R.string.start_title),
    null,
    WelcomeFlow.progress(WelcomeStage.AREAS),
    buttons = { WelcomeButton(stringResource(R.string.start_go), enabled = picked.isNotEmpty(), onClick = onNext) },
) {
    val columns = if (LocalConfiguration.current.fontScale >= WIDE_TEXT) 1 else 2
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        StartArea.entries.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                row.forEach { area -> Pick(stringResource(areaText(area)), area in picked, Modifier.weight(1f)) { onPick(area) } }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        val names = StartArea.entries.filter { it in picked }.map { stringResource(areaText(it)) }
        Text(
            if (names.isEmpty()) stringResource(R.string.start_none) else stringResource(R.string.start_seen, names.joinToString(", ")),
            Modifier.padding(top = Space.sm).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyLarge,
            color = Cp.colors.labelPrimary,
        )
        if (StartArea.FUTURES in picked) Text(stringResource(R.string.start_futures), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
        Text(stringResource(R.string.start_promise), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun Pick(
    text: String,
    on: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val c = Cp.colors
    Box(
        modifier.fillMaxWidth().clip(Radius.lg).background(if (on) c.accent else c.bgLayer2).toggleable(on, role = Role.Checkbox) { onToggle() }
            .heightIn(min = 52.dp).padding(horizontal = Space.md, vertical = Space.sm),
        Alignment.CenterStart,
    ) { Text(text, style = MaterialTheme.typography.titleSmall, color = if (on) c.onAccent else c.labelPrimary) }
}

/** One question for each picked area, whose answer brings the area's card; what Clavent can do is always the last. */
internal fun firstQuestions(picked: List<StartArea>): List<Int> =
    StartArea.entries.filter { it in picked }.take(QUESTIONS).map {
        when (it) {
            StartArea.BUDGET -> R.string.first_budget
            StartArea.MORNING -> R.string.first_morning
            StartArea.MAIL -> R.string.areas_ask_mail
            StartArea.CALENDAR -> R.string.first_calendar
            StartArea.HEALTH -> R.string.first_health
            StartArea.SOCIAL -> R.string.first_social
            StartArea.INVEST -> R.string.first_invest
            StartArea.FUTURES -> R.string.first_futures
        }
    } + R.string.welcome_job_what

private const val QUESTIONS = 4
