package dev.clavent.ui.mind

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.R
import dev.clavent.R as AR
import dev.clavent.signal.Finding
import dev.clavent.signal.Measure
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindView
import dev.clavent.ui.CardRow
import dev.clavent.ui.ProactiveCardActions
import dev.clavent.ui.proactiveRelativeText
import dev.clavent.ui.settings.areaLabel
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine

/** What the Proaktif page shows; the screen fills it from the stores, tests from fixtures. */
internal data class MindUi(
    val enabled: Boolean,
    val memory: MindMemory,
    val waiting: List<ProactiveCard>,
    val drafts: Int,
    val looking: Boolean,
    val now: Long,
    /** Hedefler is not in the menu, so it is opened from here. */
    val goals: Boolean = false,
    /** The one thing Hedefler shows here: a question that waits for the user. */
    val goalQuestion: String? = null,
    /** Tools the agent wrote that wait for a yes, as id to name (ADR-0109). */
    val tools: List<Pair<String, String>> = emptyList(),
)

internal data class MindActions(
    val onTurnOn: () -> Unit,
    val onLook: () -> Unit,
    /** The suggestion was taken: its request goes to the personal agent. */
    val onUse: (Finding, String) -> Unit,
    val onPass: (Finding) -> Unit,
    val onWhy: (Finding) -> Unit,
    val onDrafts: () -> Unit,
    val onHistory: () -> Unit,
    val cards: ProactiveCardActions,
    val onGoals: () -> Unit = {},
    val onTool: (String) -> Unit = {},
)

/** Proaktif's page (ADR-0100, maketler-2): one decision on top, then the evidence it lives on. */
@Composable
internal fun MindContent(
    ui: MindUi,
    look: MindLook,
    actions: MindActions,
) {
    val view = ui.memory.view
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.page, end = Space.page, top = Space.xs, bottom = Space.xxl),
    ) {
        item(key = "top") { TopBlock(ui, look, actions) }
        if (ui.enabled && view != null) {
            if (view.ruler.isNotEmpty()) {
                item(key = "ruler") {
                    val open = if (view.ruler.any { it.unfinished }) " " + stringResource(R.string.mind_ruler_note_open) else ""
                    Section(stringResource(R.string.mind_ruler), stringResource(R.string.mind_ruler_note) + open) { Ruler(view.ruler, look) }
                }
            }
            view.outlook?.takeIf { it.days.isNotEmpty() }?.let { o ->
                item(key = "outlook") {
                    val last = o.days.last()
                    fun lira(v: Double) = look.amount(v, Measure.LIRA)
                    Section(
                        stringResource(R.string.mind_outlook),
                        stringResource(R.string.mind_outlook_range, lira(last.low), lira(last.high), lira(o.now)),
                    ) { OutlookChart(o, look, view.day) }
                }
            }
            view.link?.let { l ->
                item(key = "link") {
                    Section(stringResource(R.string.mind_link_title), look.show(look.words.link(l))) {
                        LinkDots(l, look)
                        Note(stringResource(R.string.mind_link_note))
                    }
                }
            }
        }
        if (ui.waiting.isNotEmpty() || ui.drafts > 0 || ui.tools.isNotEmpty()) {
            item(key = "wait") { Section(stringResource(R.string.mind_wait), null) {} }
            items(ui.tools, key = { "tool:" + it.first }) { (id, name) ->
                ActionRow(stringResource(AR.string.own_card, name), stringResource(AR.string.about_look)) { actions.onTool(id) }
            }
            items(ui.waiting, key = { it.id }) { WaitingRow(it, ui.now, actions.cards) }
            if (ui.drafts > 0) {
                item(key = "drafts") {
                    ActionRow(stringResource(R.string.mind_drafts, ui.drafts), stringResource(R.string.mind_see), actions.onDrafts)
                }
            }
        }
        ui.goalQuestion?.let { q -> item(key = "goal-question") { ActionRow(q, stringResource(AR.string.goals_ask_look), actions.onGoals) } }
        if (ui.goals) item(key = "goals") { ActionRow(stringResource(AR.string.goals_title), stringResource(R.string.mind_see), actions.onGoals) }
        item(key = "history") { ActionRow(stringResource(R.string.mind_wait_all), stringResource(R.string.mind_see), actions.onHistory) }
        if (ui.enabled && ui.memory.track.isNotEmpty()) {
            item(key = "hits") { Hits(HitView.of(ui.memory.track), look) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopBlock(
    ui: MindUi,
    look: MindLook,
    actions: MindActions,
) {
    val view = ui.memory.view
    val best = view?.best
    Column(
        Modifier.fillMaxWidth().clip(Radius.panel).panelFill().panelLine(Radius.panel).padding(horizontal = Space.lg + Space.xxs, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        when {
            !ui.enabled -> {
                Headline(stringResource(R.string.mind_off_title))
                Body(stringResource(R.string.mind_off_body))
                CpButton(stringResource(R.string.proactive_consent_turn_on), actions.onTurnOn, Modifier.padding(top = Space.sm))
            }
            view == null -> {
                Headline(stringResource(R.string.mind_first_title))
                Body(stringResource(R.string.mind_first_body))
                LookButton(ui.looking, actions.onLook)
            }
            best == null -> {
                Headline(stringResource(R.string.mind_calm_title))
                Body(calm(view))
                LookButton(ui.looking, actions.onLook)
            }
            else -> {
                val s = look.saying(best, ui.memory)
                Headline(s.title)
                if (s.why.isNotBlank()) Body(s.why)
                FlowRow(
                    Modifier.fillMaxWidth().padding(top = Space.sm),
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    CpButton(s.action, { actions.onUse(best, s.request) })
                    CpButton(stringResource(R.string.proactive_why_action), { actions.onWhy(best) }, primary = false)
                    androidx.compose.material3.TextButton(onClick = { actions.onPass(best) }) {
                        Text(stringResource(R.string.proactive_skip), color = Cp.colors.labelTertiary)
                    }
                }
            }
        }
    }
}

@Composable
private fun calm(view: MindView): String =
    when {
        view.findings.isNotEmpty() -> stringResource(R.string.mind_calm_some, view.findings.size)
        view.ruler.none { it.position != null } -> stringResource(R.string.mind_calm_learning)
        else -> stringResource(R.string.mind_calm_none)
    }

@Composable
internal fun LookButton(
    looking: Boolean,
    onLook: () -> Unit,
) {
    CpButton(
        stringResource(if (looking) R.string.mind_looking else R.string.mind_look_now),
        onLook,
        Modifier.padding(top = Space.sm),
        primary = false,
        busy = looking,
    )
}

@Composable
private fun Headline(text: String) {
    Text(
        text,
        Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineMedium,
        color = Cp.colors.labelPrimary,
    )
}

@Composable
internal fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)
}

@Composable
internal fun Note(text: String) {
    Text(text, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
}

/** A titled part of the page: a sentence that says it, then the picture that shows it. */
@Composable
internal fun Section(
    title: String,
    sentence: String?,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = Space.xxl)) {
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = Cp.colors.labelPrimary,
        )
        if (sentence != null) {
            Text(
                sentence,
                Modifier.padding(top = Space.xs, bottom = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelTertiary,
            )
        }
        content()
    }
}

/** A waiting card as one line; a tap opens the whole card with everything it can do. */
@Composable
private fun WaitingRow(
    card: ProactiveCard,
    now: Long,
    actions: ProactiveCardActions,
) {
    var open by rememberSaveable(card.id) { mutableStateOf(false) }
    if (open) {
        CardRow(card, now, actions)
        return
    }
    val call = card.action?.takeIf { it.startsWith("tel:") }
    Line(card.title, proactiveRelativeText(card.createdAt, now), { open = true }) {
        Go(stringResource(if (call != null) R.string.proactive_call_back else R.string.mind_open)) {
            if (call != null) actions.onCallBack(card) else open = true
        }
    }
}

@Composable
private fun ActionRow(
    title: String,
    action: String,
    onClick: () -> Unit,
) {
    Line(title, null, onClick) {
        Text(action, Modifier.padding(start = Space.md), style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText)
    }
}

@Composable
private fun Go(
    text: String,
    onClick: () -> Unit,
) {
    Text(
        text,
        Modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight()
            .padding(start = Space.lg),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.accentText,
    )
}

@Composable
internal fun Line(
    title: String,
    detail: String?,
    onClick: (() -> Unit)?,
    trailing: @Composable () -> Unit = {},
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = c.labelPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
            trailing()
        }
        HorizontalDivider(color = c.border)
    }
}

@Composable
private fun Hits(
    hits: HitView,
    look: MindLook,
) {
    val due = hits.firstDue
    if (hits.marks.isEmpty() && due == null) return
    Section(stringResource(R.string.mind_hits), null) {
        if (hits.marks.isEmpty()) {
            Note(stringResource(R.string.mind_hits_open, look.words.shortDay(checkNotNull(due))))
        } else {
            Column(Modifier.padding(top = Space.md)) { HitMarks(hits.marks) }
            val count = stringResource(R.string.mind_hits_count, hits.marks.size, hits.marks.count { it })
            val weak = hits.weak?.let { " " + stringResource(R.string.mind_hits_weak, stringResource(areaLabel(it))) }
            Note(count + weak.orEmpty())
        }
    }
}
