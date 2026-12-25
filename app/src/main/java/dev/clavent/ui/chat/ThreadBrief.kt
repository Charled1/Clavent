package dev.clavent.ui.chat

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.home.DigestFeedback
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date

@Composable
internal fun ThreadInserts(
    day: ThreadDay,
    placement: ThreadTimeline,
    key: String?,
    navigate: (Destination) -> Unit,
    watch: () -> Unit,
) {
    val cards = placement.before[key].orEmpty()
    cards.filter { it.time < day.midnight }.forEach { BackgroundMessage(it) }
    if (placement.briefBefore == key && day.hasBrief) ThreadBrief(day, navigate, watch)
    cards.filter { it.time >= day.midnight }.forEach { BackgroundMessage(it) }
}

private enum class Summary { WAITING, HEALTH, MONEY }

@Composable
private fun ThreadBrief(
    day: ThreadDay,
    navigate: (Destination) -> Unit,
    watch: () -> Unit,
) {
    val pages =
        buildList {
            if (day.waiting.isNotEmpty()) add(Summary.WAITING)
            if (day.hasHealth) add(Summary.HEALTH)
            if (day.hasMoney) add(Summary.MONEY)
        }
    val morning = LocalTime.now().isBefore(LocalTime.NOON)
    Column(Modifier.fillMaxWidth().padding(vertical = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(
            stringResource(R.string.thread_date, day.date.format(DateTimeFormatter.ofPattern("d MMMM"))),
            Modifier.align(Alignment.CenterHorizontally).background(Cp.colors.bgLayer1, CircleShape)
                .padding(horizontal = Space.md, vertical = Space.xs),
            style = MaterialTheme.typography.labelMedium,
        )
        if (morning) Text(stringResource(R.string.thread_greet), style = MaterialTheme.typography.headlineSmall)
        day.hint?.let { Hint(it) { navigate(Destination.PROACTIVE) } }
        day.digest?.let {
            var full by remember(it) { mutableStateOf(false) }
            Text(
                it,
                Modifier.clickable { full = !full },
                color = Cp.colors.labelSecondary,
                maxLines = if (full) Int.MAX_VALUE else DIGEST_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (pages.isNotEmpty()) Carousel(day, pages, navigate)
        if (pages.isNotEmpty() || day.digest != null) DigestFeedback(day.date.toString() + "/MORNING")
        if (day.timeline.isNotEmpty()) Timeline(day, morning, watch)
    }
}

/** Proaktif's suggestion, one line; the reason and the button are on its own page. */
@Composable
private fun Hint(
    text: String,
    onOpen: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Cp.colors.accentSoft)
            .clickable(role = Role.Button, onClick = onOpen).heightIn(min = 56.dp)
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        Icon(CpIcons.ChevronRight, null, tint = Cp.colors.accentText)
    }
}

@Composable
private fun Carousel(
    day: ThreadDay,
    pages: List<Summary>,
    navigate: (Destination) -> Unit,
) {
    val pager = rememberPagerState(pageCount = { pages.size })
    Row {
        Text(stringResource(R.string.thread_brief), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (pages.size > 1) Text(stringResource(R.string.thread_pages, pager.currentPage + 1, pages.size))
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pager,
            pageSize = if (pages.size == 1) PageSize.Fill else PageSize.Fixed(maxWidth * PAGE_WIDTH),
            pageSpacing = Space.sm,
        ) {
            Column(
                Modifier.fillMaxWidth().background(Cp.colors.bgLayer1, RoundedCornerShape(16.dp)).padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                when (pages[it]) {
                    Summary.WAITING -> Waiting(day.waiting, navigate)
                    Summary.HEALTH -> Health(day)
                    Summary.MONEY -> Money(day)
                }
            }
        }
    }
    if (pages.size > 1) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            repeat(pages.size) {
                val color = if (pager.currentPage == it) Cp.colors.accent else Cp.colors.labelTertiary
                Box(Modifier.padding(Space.xs).size(6.dp).background(color, CircleShape))
            }
        }
    }
}

@Composable
private fun Waiting(
    cards: List<BackgroundCard>,
    navigate: (Destination) -> Unit,
) {
    val open = rememberCardOpener(navigate)
    Text(stringResource(R.string.thread_waiting, cards.size), style = MaterialTheme.typography.headlineSmall)
    cards.forEach { card ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open(card) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Box(Modifier.size(8.dp).background(Cp.colors.accent, CircleShape))
            Text(card.title, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(CpIcons.ChevronRight, null)
        }
    }
}

@Composable
private fun Health(day: ThreadDay) {
    Text(stringResource(R.string.thread_health))
    day.steps?.let { steps ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            day.goal?.let {
                CircularProgressIndicator(
                    progress = { (steps / it).toFloat().coerceIn(0f, 1f) },
                    color = Cp.colors.success,
                )
            }
            Text(
                pluralStringResource(R.plurals.steps, steps.toInt(), steps),
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
    day.sleep?.let { Text(it, Modifier.background(Cp.colors.bgLayer2, CircleShape).padding(Space.sm)) }
}

@Composable
private fun Money(day: ThreadDay) {
    Text(stringResource(R.string.thread_money))
    day.spent?.let { Text(stringResource(R.string.thread_spent, it), style = MaterialTheme.typography.titleLarge) }
    day.pnl?.let { Text(stringResource(R.string.thread_pnl, it), style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun Timeline(
    day: ThreadDay,
    morning: Boolean,
    watch: () -> Unit,
) {
    var expanded by remember(day.date, morning) { mutableStateOf(morning) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = !expanded },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.thread_today), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Icon(if (expanded) CpIcons.ChevronDown else CpIcons.ChevronRight, null)
    }
    if (expanded) day.timeline.forEach { EventRow(it, watch) }
}

@Composable
private fun EventRow(
    event: ThreadEvent,
    watch: () -> Unit,
) {
    val highlight = event.phase == ThreadPhase.ATTENTION
    val opacity = if (event.phase == ThreadPhase.PLANNED) PLANNED_ALPHA else 1f
    val backdrop = if (highlight) Modifier.background(Cp.colors.accentSoft, RoundedCornerShape(12.dp)) else Modifier
    val clock = DateFormat.getTimeFormat(LocalContext.current)
    Row(
        Modifier.fillMaxWidth().alpha(opacity).then(backdrop).padding(Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(clock.format(Date(event.time)), style = MaterialTheme.typography.labelMedium)
        if (event.phase == ThreadPhase.RUNNING) ThreadPulse(green = true)
        Text(event.name, Modifier.weight(1f))
        when (event.phase) {
            ThreadPhase.DONE -> Icon(CpIcons.Check, stringResource(R.string.thread_done), tint = Cp.colors.success)
            ThreadPhase.ATTENTION ->
                Text(
                    stringResource(R.string.thread_priority),
                    Modifier.background(Cp.colors.brand, CircleShape).padding(Space.sm),
                    color = Cp.colors.onBrand,
                    style = MaterialTheme.typography.labelSmall,
                )
            ThreadPhase.RUNNING -> TextButton(onClick = watch) { Text(stringResource(R.string.jobs_watch)) }
            ThreadPhase.PLANNED ->
                Text(stringResource(R.string.thread_planned), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private const val DIGEST_LINES = 4
private const val PLANNED_ALPHA = 0.5f
private const val PAGE_WIDTH = 0.85f
