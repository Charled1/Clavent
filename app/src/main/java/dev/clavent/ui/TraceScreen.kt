package dev.clavent.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.trace.TraceRun
import dev.clavent.ui.chat.StepVoice
import dev.clavent.ui.settings.durationText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** What the agent did, chats and tasks alike: the day in one sentence, its hours, and each job by the name the user knows. */
@Composable
fun TraceScreen(
    app: ClaventApp,
    onClose: () -> Unit,
) {
    val runs by app.traces.runs.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val working = runs.any { it.endedAt == null }
    LaunchedEffect(working) {
        while (working) {
            delay(TICK_MS)
            now = LocalDateTime.now()
        }
    }
    Surface(Modifier.fillMaxSize(), color = Cp.colors.bgBase) {
        Column(Modifier.fillMaxSize().page().systemBarsPadding()) {
            CpTopBar(
                stringResource(R.string.nav_traces),
                leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onClose, tint = Cp.colors.labelPrimary) },
            )
            DidPage(runs, now, app::taskName) { id -> withContext(Dispatchers.IO) { app.traces.get(id) } }
        }
    }
}

@Composable
internal fun DidPage(
    runs: List<TraceRun>,
    now: LocalDateTime,
    name: (String) -> String,
    load: suspend (String) -> TraceRun?,
) {
    var halfOnly by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    val did = remember(runs, now, halfOnly) { did(runs, now, halfOnly, name = name) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.page, end = Space.page, bottom = Space.xxl)) {
        item {
            DidSummary(did) {
                halfOnly = true
                opened = null
            }
            if (halfOnly) MoneyGo(stringResource(R.string.did_show_all), Modifier) { halfOnly = false }
        }
        items(did.days, key = { it.date.toString() }) { day ->
            MoneySection(dayName(day.date, now.toLocalDate())) {
                day.rows.forEach { row ->
                    val key = row.runs.last().id
                    DidRowView(row, now, opened == key, load) { opened = if (opened == key) null else key }
                }
            }
        }
    }
}

@Composable
private fun DidSummary(
    did: Did,
    onHalf: () -> Unit,
) {
    val done = did.finished
    if (done == 0) {
        MoneyHeadline(stringResource(R.string.did_today_none))
    } else {
        val count = pluralStringResource(R.plurals.did_today, done, done)
        val words = if (did.half > 0) listOf(SentenceWord(pluralStringResource(R.plurals.did_half, did.half, did.half), onHalf)) else emptyList()
        WordSentence(
            "$count " + if (words.isEmpty()) stringResource(R.string.did_all_done) else "%1\$s.",
            words,
            MaterialTheme.typography.headlineSmall,
            Modifier.padding(top = Space.md, bottom = Space.sm),
            Cp.colors.labelPrimary,
        )
    }
    if (did.today.isEmpty()) return
    MoneyText(stringResource(R.string.did_worked, durationText(did.workedMs)))
    DayRibbon(did.today)
}

/** The hours of the day with each job where it ran; the colour is how it ended. */
@Composable
private fun DayRibbon(runs: List<TraceRun>) {
    val c = Cp.colors
    val label = stringResource(R.string.did_ribbon)
    val zone = ZoneId.systemDefault()
    Canvas(
        Modifier.fillMaxWidth().padding(top = Space.lg).height(36.dp).clip(Radius.md).background(c.bgLayer2).semantics { contentDescription = label },
    ) {
        val pad = 8.dp.toPx()
        val least = 4.dp.toPx()
        // Oldest first, so that what is happening now lies on top; what went wrong is never covered.
        runs.sortedBy { it.startedAt }.sortedBy { it.end == DidEnd.HALF }.forEach { run ->
            val from = Instant.ofEpochMilli(run.startedAt).atZone(zone).toLocalTime().toSecondOfDay()
            val wide = axis(run.lasted(System.currentTimeMillis().coerceAtMost(run.startedAt + MOST_MS)) / 1000f, DAY_S, size.width - 2 * pad).coerceAtLeast(least)
            val x = axis(from, DAY_S, size.width - pad, pad).coerceAtMost(size.width - pad - wide)
            val color =
                when (run.end) {
                    DidEnd.RUNNING -> c.accent
                    DidEnd.DONE -> c.success
                    DidEnd.HALF -> c.warn
                    DidEnd.STOPPED -> c.labelTertiary
                }
            drawRoundRect(color, Offset(x, pad), Size(wide, size.height - 2 * pad), CornerRadius(2.dp.toPx()))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = c.labelTertiary) }
    }
}

@Composable
private fun DidRowView(
    row: DidRow,
    now: LocalDateTime,
    open: Boolean,
    load: suspend (String) -> TraceRun?,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val zone = ZoneId.systemDefault()
    val run = row.runs.first()
    val nowMs = now.atZone(zone).toInstant().toEpochMilli()
    Column(Modifier.animateContentSize(Motion.move())) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(role = Role.Button, onClickLabel = stringResource(if (open) R.string.did_close else R.string.did_open), onClick = onClick)
                .heightIn(min = 48.dp).padding(vertical = Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(
                Instant.ofEpochMilli(run.startedAt).atZone(zone).format(CLOCK),
                Modifier.widthIn(min = 40.dp).alignByBaseline(),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
            Column(Modifier.weight(1f).alignByBaseline()) {
                Text(
                    row.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = if (open) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val (text, color) = ending(row)
                if (text != null) Text(text, style = MaterialTheme.typography.bodySmall, color = color)
            }
            Text(
                durationText(row.runs.sumOf { it.lasted(nowMs) }),
                Modifier.alignByBaseline(),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        // Of several the one that did not work is what one wants to see.
        if (open) DidSteps(row.runs.firstOrNull { it.end == DidEnd.HALF } ?: run, load)
        HorizontalDivider(color = c.border)
    }
}

/** How it ended, only where there is something to say. */
@Composable
private fun ending(row: DidRow): Pair<String?, Color> {
    val c = Cp.colors
    val n = row.runs.size
    if (n > 1) {
        return if (row.half == 0) {
            pluralStringResource(R.plurals.did_times, n, n) to c.labelTertiary
        } else {
            pluralStringResource(R.plurals.did_times_half, n, n, row.half) to c.warn
        }
    }
    return when (row.runs.first().end) {
        DidEnd.RUNNING -> stringResource(R.string.did_running) to c.accentText
        DidEnd.HALF -> stringResource(R.string.did_failed) to c.warn
        DidEnd.STOPPED -> stringResource(R.string.did_stopped) to c.labelTertiary
        DidEnd.DONE -> null to c.labelTertiary
    }
}

@Composable
private fun DidSteps(
    run: TraceRun,
    load: suspend (String) -> TraceRun?,
) {
    val c = Cp.colors
    val full by produceState<TraceRun?>(null, run) { value = load(run.id) ?: run }
    val shown = full ?: return
    val steps = remember(shown) { didSteps(shown.steps) }
    Column(
        Modifier.fillMaxWidth().padding(start = 52.dp, bottom = Space.md)
            .drawBehind { drawLine(c.border, Offset.Zero, Offset(0f, size.height), 2.dp.toPx()) }
            .padding(start = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (steps.isEmpty()) Text(stringResource(R.string.did_no_steps), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        steps.forEach { step ->
            val voice = remember(step) { StepVoice.of(step.tool, step.about) }
            val said = voice.arg?.let { stringResource(voice.did, it) } ?: stringResource(voice.did)
            val times = if (step.times > 1) stringResource(R.string.did_step_times, said, step.times) else said
            Row(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (step.failed) stringResource(R.string.did_step_failed, times) else times,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (step.failed) c.warn else c.labelPrimary,
                )
                if (step.ms >= WORTH_MS) Text(durationText(step.ms), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
        }
        shown.pace?.let { PaceLine(it.steps, it.again, it.tool, it.times) }
        if (shown.tokens > 0) {
            val n = shown.tokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            Text(pluralStringResource(R.plurals.tokens, n, n), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
    }
}

@Composable
private fun dayName(
    day: LocalDate,
    today: LocalDate,
): String =
    when (day) {
        today -> stringResource(R.string.thread_today)
        today.minusDays(1) -> stringResource(R.string.history_day_yesterday)
        else -> day.format(DateTimeFormatter.ofPattern("d MMMM EEEE", LocalConfiguration.current.locales[0]))
    }

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private const val DAY_S = 86_400f
private const val TICK_MS = 5_000L
private const val WORTH_MS = 1_000L

/** A job that seems to run for hours is a wide bar at most, not the whole day. */
private const val MOST_MS = 3_600_000L
