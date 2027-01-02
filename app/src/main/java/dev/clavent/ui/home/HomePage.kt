package dev.clavent.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.chat.ThreadPhase
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import java.time.LocalTime

/** An area as the page shows it: its name and, where there is one, today's one fact about it. */
internal data class HomeArea(
    val key: String,
    val name: String,
    val fact: String?,
)

/** Everything the home page shows, already read; tests draw any day of any user from it. */
internal data class HomeUi(
    val now: LocalTime,
    val greeting: String,
    val state: DayState,
    val mine: List<DayMark> = emptyList(),
    val work: DayWork = DayWork(),
    val asks: List<HomeAsk> = emptyList(),
    /** Today's written summary and what it was made from. */
    val digest: TodayDigestCard? = null,
    /** The switched-on areas, in their fixed order. */
    val areas: List<HomeArea> = emptyList(),
)

internal class HomePageActions(
    val calendar: () -> Unit = {},
    /** Opens the calendar to the page; null when it is open already. */
    val seeCalendar: (() -> Unit)? = null,
    val jobs: () -> Unit = {},
    val area: (String) -> Unit = {},
    val edit: () -> Unit = {},
    val map: () -> Unit = {},
    val yes: (HomeAsk) -> Unit = {},
    val no: (HomeAsk) -> Unit = {},
    val never: (HomeAsk) -> Unit = {},
    val clock: (LocalTime) -> String = { "%02d:%02d".format(it.hour, it.minute) },
)

private const val WIDE_TEXT = 1.3f

/** The home page (maketler-8): the day in a sentence, the day as a line, one question, then the areas. */
@Composable
internal fun HomePageView(
    ui: HomeUi,
    act: HomePageActions,
    modifier: Modifier = Modifier,
    /** What stands under the question; empty on a day that already has something to show. */
    under: @Composable () -> Unit = {},
) {
    val c = Cp.colors
    Column(modifier.fillMaxWidth().padding(horizontal = Space.page)) {
        Text(
            headline(ui, act.clock),
            Modifier.padding(top = Space.md, bottom = Space.sm).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
            color = c.labelPrimary,
        )
        workLine(ui, act.clock)?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = c.labelSecondary) }
        if (ui.state == DayState.Unknown) act.seeCalendar?.let { Go(stringResource(R.string.perm_card_allow), onClick = it) }
        ui.digest?.let { Digest(it) }
        if (ui.mine.isNotEmpty() || ui.work.marks.isNotEmpty()) {
            DayLine(
                ui.mine,
                ui.work.marks,
                ui.now.hour + ui.now.minute / MINUTES,
                act.clock(ui.now),
                spokenDay(ui, act.clock),
                act.calendar,
                act.jobs,
                Modifier.padding(top = Space.xl),
            )
        }
        firstAsk(ui.asks)?.let { Ask(it, act) }
        under()
        Areas(ui.areas, act)
    }
}

private const val MINUTES = 60f

@Composable
private fun turkish() = LocalConfiguration.current.locales[0].language == "tr"

@Composable
private fun headline(
    ui: HomeUi,
    clock: (LocalTime) -> String,
): String =
    when (val s = ui.state) {
        is DayState.Busy -> stringResource(R.string.day_busy, s.title, hourAt(s.until, clock(s.until), turkish()))
        is DayState.FreeUntil -> stringResource(R.string.day_free_until, hourTo(s.at, clock(s.at), turkish()), s.title)
        is DayState.Reminder -> stringResource(R.string.day_reminder_next, hourAt(s.at, clock(s.at), turkish()), s.text)
        DayState.Over -> stringResource(R.string.day_over)
        DayState.Empty -> stringResource(R.string.day_empty)
        DayState.Unknown -> ui.greeting
    }

/** What the agent did, what it does now or next, and how many questions it has; null when there is nothing to tell. */
@Composable
private fun workLine(
    ui: HomeUi,
    clock: (LocalTime) -> String,
): String? {
    val w = ui.work
    val questions = questionCount(ui.asks)
    val next = w.next
    return listOfNotNull(
        if (ui.state == DayState.Unknown) stringResource(R.string.day_calendar_closed) else null,
        w.running?.let { stringResource(R.string.day_running, it) },
        w.done.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_done, it, it) },
        w.stuck.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_stuck, it, it) },
        if (w.running == null && w.done == 0 && next != null) {
            stringResource(R.string.day_first_job, hourAt(next.first, clock(next.first), turkish()), next.second)
        } else {
            null
        },
        questions.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.day_questions, it, it) },
    ).joinToString(" ").ifBlank { null }
}

@Composable
private fun spokenDay(
    ui: HomeUi,
    clock: (LocalTime) -> String,
): Pair<String, String> {
    fun time(h: Float) = clock(LocalTime.MIN.plusMinutes((h * MINUTES).toLong().coerceAtMost(LAST_MINUTE)))
    val mine = ui.mine.joinToString(", ") { "${time(it.from)} ${it.title}" }
    val phase =
        mapOf(
            ThreadPhase.DONE to stringResource(R.string.thread_done),
            ThreadPhase.ATTENTION to stringResource(R.string.day_spoken_stuck),
            ThreadPhase.RUNNING to stringResource(R.string.thread_running),
            ThreadPhase.PLANNED to stringResource(R.string.thread_planned),
        )
    val work = ui.work.marks.joinToString(", ") { "${time(it.hour)} ${it.name}, ${phase.getValue(it.phase)}" }
    val none = stringResource(R.string.day_spoken_none)
    return stringResource(R.string.day_spoken_you, mine.ifBlank { none }) to stringResource(R.string.day_spoken_me, work.ifBlank { none })
}

private const val LAST_MINUTE = 1439L

/** The written summary opens where it stands. */
@Composable
private fun Digest(card: TodayDigestCard) {
    var open by rememberSaveable(card.feedbackKey) { mutableStateOf(false) }
    Go(stringResource(if (open) R.string.day_digest_close else R.string.day_digest_open, card.title)) { open = !open }
    if (open) {
        Text(card.body, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary)
        card.provenance?.let {
            Text(it, Modifier.padding(vertical = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
        card.feedbackKey?.let { DigestFeedback(it) }
    }
}

/** The one thing the page wants from the user, on the only filled panel. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Ask(
    ask: HomeAsk,
    act: HomePageActions,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(top = Space.lg).clip(Radius.xl).panelFill().panelLine(Radius.xl).padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(ask.title, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary, maxLines = 5, overflow = TextOverflow.Ellipsis)
        ask.note?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        FlowRow(
            Modifier.padding(top = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            CpButton(ask.yes, { act.yes(ask) })
            ask.no?.let { Go(it, quiet = true) { act.no(ask) } }
            ask.never?.let { Go(it, quiet = true) { act.never(ask) } }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Areas(
    areas: List<HomeArea>,
    act: HomePageActions,
) {
    var all by rememberSaveable { mutableStateOf(false) }
    val first = homeAreas(areas.map { it.key }.toSet())
    val shown = if (all) areas else areas.filter { it.key in first }
    val columns = if (LocalConfiguration.current.fontScale >= WIDE_TEXT) 1 else 2
    Column(Modifier.fillMaxWidth().padding(top = Space.lg)) {
        shown.chunked(columns).forEachIndexed { i, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
                row.forEach { a ->
                    Column(Modifier.weight(1f)) {
                        if (i > 0) HorizontalDivider(color = Cp.colors.border)
                        Column(
                            Modifier.fillMaxWidth().clickable(role = Role.Button) { act.area(a.key) }.heightIn(min = 60.dp).padding(vertical = Space.sm),
                        ) {
                            Text(a.name, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
                            a.fact?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            if (areas.size > first.size) Go(stringResource(if (all) R.string.day_areas_less else R.string.day_areas_all)) { all = !all }
            Go(stringResource(R.string.home_edit), onClick = act.edit)
            Go(stringResource(R.string.atlas_show_map), onClick = act.map)
        }
    }
}

@Composable
private fun Go(
    text: String,
    quiet: Boolean = false,
    onClick: () -> Unit,
) {
    Text(
        text,
        Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight(),
        style = MaterialTheme.typography.labelLarge,
        color = if (quiet) Cp.colors.labelTertiary else Cp.colors.accentText,
    )
}
