package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyChoice
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.label
import dev.clavent.futures.ChangeStory
import dev.clavent.futures.Council
import dev.clavent.futures.Evidence
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.Luck
import dev.clavent.futures.Position
import dev.clavent.futures.Proposal
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleMode
import dev.clavent.futures.SeatRecord
import dev.clavent.futures.Spread
import dev.clavent.futures.Stats
import dev.clavent.futures.Trial
import dev.clavent.futures.Trials
import dev.clavent.futures.Verdict
import dev.clavent.futures.displaySummary
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Space

/** A change with what the trades did before and after it. */
internal class ToldChange(
    val view: RuleChangeView,
    val story: ChangeStory,
)

/** A lesson with the results of the trades that were opened with it in mind, oldest first. */
internal class UsedLesson(
    val lesson: Lesson,
    val results: List<Double>,
)

internal class LearnedView(
    /** The newest changes of the last month, by anyone. */
    val changes: List<ToldChange>,
    val trials: List<Trial>,
    val rules: List<LearnedRule>,
    val lessons: List<UsedLesson>,
    val seats: List<SeatRecord> = emptyList(),
) {
    companion object {
        private const val MONTH = 30L * 24 * 3_600_000

        fun of(
            views: List<RuleChangeView>,
            changes: List<RuleChange>,
            positions: List<Position>,
            proposals: List<Proposal>,
            rules: List<LearnedRule>,
            lessons: List<Lesson>,
            contextId: String?,
            portfolio: Long,
            changedAt: (FuturesSetting) -> Long,
            now: Long,
        ): LearnedView {
            val own = positions.filter { it.contextId == contextId }
            val used = proposals.flatMap { p -> p.lessonsUsed.map { it to p.id } }.groupBy({ it.first }, { it.second })
            val results = Stats.decisions(own).filter { it.r != null }.associateBy { it.proposalId }
            return LearnedView(
                changes =
                    views.filter { !it.change.rejected && it.change.undoes == null && it.change.at >= now - MONTH }
                        .map { ToldChange(it, ChangeStory.of(it.change, changes, positions, contextId)) },
                trials =
                    Trials.of(own.filter { it.portfolio == portfolio }) { key -> FuturesSetting.fromRuleKey(key)?.let(changedAt) ?: 0L }
                        .sortedByDescending { it.experiment.size },
                rules = rules,
                lessons =
                    lessons.map { l -> UsedLesson(l, used[l.id].orEmpty().mapNotNull { results[it] }.sortedBy { it.closedAt }.mapNotNull { it.r }) }
                        .sortedWith(compareByDescending<UsedLesson> { it.results.size }.thenByDescending { it.lesson.createdAt }),
                seats = Council.records(proposals, own),
            )
        }
    }
}

internal class LearnedActions(
    val undo: (RuleChange) -> Unit,
    val forgetLesson: (Lesson) -> Unit,
    val forgetRule: (LearnedRule) -> Unit,
    val tables: () -> Unit,
)

/** Öğrendiğim: every change with its before and after, what is still being tried, and the lessons in use. */
@Composable
internal fun LearnedPage(
    view: LearnedView,
    act: LearnedActions,
) {
    val cash = rememberCash()
    var sure by rememberSaveable { mutableIntStateOf(90) }
    val standing = view.changes.filterNot { it.view.undone }
    val worked = standing.count { t -> t.story.better?.let { it >= sure / 100.0 } == true }
    MoneyHeadline(
        when {
            standing.isEmpty() -> stringResource(R.string.vd_learn_none)
            worked == 0 -> pluralStringResource(R.plurals.vd_learn_head_open, standing.size, standing.size)
            else -> pluralStringResource(R.plurals.vd_learn_head, standing.size, standing.size, worked)
        },
    )
    MoneyText(stringResource(if (view.changes.isEmpty()) R.string.vd_learn_none_text else R.string.vd_learn_text))
    view.changes.take(CHANGES).forEach { Change(it, sure, cash, act.undo) }
    if (view.changes.any { it.story.better != null }) {
        val name = stringResource(R.string.vd_sure)
        MoneyChoice(name, cash.percent(sure.toDouble()))
        Box(Modifier.semantics { contentDescription = name }) { CpSlider(sure, 70..99) { sure = it } }
        MoneyNote(stringResource(R.string.vd_sure_note))
    }
    Trying(view.trials, cash)
    SeatRecords(view.seats)
    Bans(view.rules, act)
    Remembered(view.lessons, act)
    MoneyGo(stringResource(R.string.vd_tables_go), Modifier.padding(top = Space.lg)) { act.tables() }
}

@Composable
private fun Change(
    told: ToldChange,
    sure: Int,
    cash: Cash,
    onUndo: (RuleChange) -> Unit,
) {
    val context = LocalContext.current
    val c = Cp.colors
    val change = told.view.change
    val values = ruleChangeValues(context, change)
    MoneySection(ruleChangeName(context, change) + values?.let { ", $it" }.orEmpty()) {
        ruleChangeReason(context, change)?.let { MoneyText(it) }
        MoneyNote(ruleChangeWho(context, change))
        val before = Spread.of(told.story.before)
        val after = Spread.of(told.story.after)
        val better = told.story.better
        if (!told.view.undone && before != null && after != null) BeforeAfter(before, after, sure, cash)
        Row(Modifier.fillMaxWidth().padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    told.view.undone -> stringResource(R.string.vd_change_undone)
                    better == null -> pluralStringResource(R.plurals.vd_change_early, told.story.after.size, told.story.after.size)
                    better >= sure / 100.0 -> stringResource(R.string.vd_change_worked, cash.chance(better))
                    better <= 1 - sure / 100.0 -> stringResource(R.string.vd_change_worse, cash.chance(1 - better))
                    else -> stringResource(R.string.vd_change_unclear, cash.chance(maxOf(better, 1 - better)))
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelPrimary,
            )
            if (told.view.undoable) MoneyGo(stringResource(R.string.vd_undo)) { onUndo(change) }
        }
    }
}

@Composable
private fun BeforeAfter(
    before: Spread,
    after: Spread,
    sure: Int,
    cash: Cash,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val names = listOf(stringResource(R.string.vd_before, before.trades), stringResource(R.string.vd_after, after.trades))
    val z = Luck.width(sure / 100.0)
    val spoken = names[0] + " " + cash.ten(before.avg) + ", " + names[1] + " " + cash.ten(after.avg)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(92.dp).clearAndSetSemantics { contentDescription = spoken }) {
        val left = size.width * 0.32f
        val lim = 1.0
        val floor = size.height - 22.dp.toPx()

        fun x(v: Double) = axis(v, 2 * lim, size.width - 8.dp.toPx(), left, -lim, clip = true)
        drawLine(c.borderStrong, Offset(x(0.0), 0f), Offset(x(0.0), floor), 1.dp.toPx())
        listOf(before, after).forEachIndexed { i, s ->
            val y = (16 + i * 32).dp.toPx()
            val now = i == 1
            label(measurer, names[i], if (now) strong else small, Offset(0f, y))
            drawLine(if (now) c.accent else c.borderStrong, Offset(x(s.low(z)), y), Offset(x(s.high(z)), y), 4.dp.toPx(), StrokeCap.Round)
            drawCircle(if (now) c.accent else c.labelTertiary, 6.dp.toPx(), Offset(x(s.avg), y))
            if (!now) drawCircle(c.bgBase, 4.dp.toPx(), Offset(x(s.avg), y))
        }
        for (v in listOf(-0.75, 0.0, 0.75)) {
            label(measurer, if (v == 0.0) "0" else cash.signed(v * 10), small, Offset(x(v), size.height - 8.dp.toPx()), 0.5f)
        }
    }
}

/** What runs on virtual trades and has not changed anything: the next look comes at a fixed count. */
@Composable
private fun Trying(
    trials: List<Trial>,
    cash: Cash,
) {
    if (trials.isEmpty()) return
    val context = LocalContext.current
    val c = Cp.colors
    MoneySection(stringResource(R.string.vd_try), stringResource(R.string.vd_try_text)) {
        trials.take(TRIALS).forEach { t ->
            val setting = FuturesSetting.fromRuleKey(t.key)
            val value = setting?.let { settingValueText(context, it, FuturesSetting.canonicalNumber(t.value)) } ?: cash.number(t.value, 2)
            val name = stringResource(setting?.let(::settingTitleRes) ?: ruleTitleRes(t.key))
            val have = minOf(t.experiment.size, t.normal.size)
            val need = Evidence.nextLook(have)
            val text =
                when (val v = t.verdict) {
                    is Verdict.Better -> stringResource(R.string.vd_try_better, cash.ten(v.range.avg))
                    is Verdict.Worse -> stringResource(R.string.vd_try_worse, cash.ten(v.range.avg))
                    is Verdict.Unclear, is Verdict.NotEnough ->
                        if (need == null) stringResource(R.string.vd_try_same) else stringResource(R.string.vd_try_more, have, need)
                }
            Column(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(R.string.vd_try_name, name, value, humanSetup(t.setup)), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                if (need != null) {
                    Canvas(Modifier.fillMaxWidth().padding(vertical = Space.xs).height(6.dp)) {
                        drawPath(bar(0f, 0f, size.width, size.height, 3.dp.toPx()), c.bgModule)
                        if (have > 0) drawPath(bar(0f, 0f, axis(have, need, size.width), size.height, 3.dp.toPx()), c.accent)
                    }
                }
                Text(text, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
        }
    }
}

@Composable
private fun Bans(
    rules: List<LearnedRule>,
    act: LearnedActions,
) {
    if (rules.isEmpty()) return
    MoneySection(stringResource(R.string.vd_bans)) {
        rules.sortedByDescending { it.mode == RuleMode.BLOCK }.forEachIndexed { i, rule ->
            Kept(rule.text, null, stringResource(if (rule.mode == RuleMode.BLOCK) R.string.vd_ban_blocks else R.string.vd_ban_warns), i == rules.lastIndex) { act.forgetRule(rule) }
        }
    }
}

@Composable
private fun Remembered(
    lessons: List<UsedLesson>,
    act: LearnedActions,
) {
    var shown by rememberSaveable { mutableIntStateOf(LESSONS) }
    if (lessons.isEmpty()) return
    MoneySection(stringResource(R.string.vd_lessons), stringResource(R.string.vd_lessons_text)) {
        val rows = lessons.take(shown)
        rows.forEachIndexed { i, l ->
            val n = l.results.size
            val text = if (n == 0) stringResource(R.string.vd_lesson_unused) else pluralStringResource(R.plurals.vd_lesson_used, n, n, l.results.count { it > 0 })
            Kept(l.lesson.displaySummary(), l.results.map { it > 0 }, text, i == rows.lastIndex) { act.forgetLesson(l.lesson) }
        }
        if (lessons.size > shown) MoneyGo(stringResource(R.string.vd_lessons_more, lessons.size - shown), Modifier) { shown += LESSONS * 2 }
    }
}

/** A sentence that is remembered, with a dot for each time it was used: full when that trade gained. */
@Composable
private fun Kept(
    text: String,
    dots: List<Boolean>?,
    detail: String,
    last: Boolean,
    onForget: () -> Unit,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            if (!dots.isNullOrEmpty()) {
                Canvas(Modifier.fillMaxWidth().padding(vertical = Space.xs).height(12.dp).clearAndSetSemantics {}) {
                    val step = 14.dp.toPx()
                    dots.takeLast((size.width / step).toInt().coerceAtLeast(1)).forEachIndexed { i, won ->
                        val at = Offset(step * i + 6.dp.toPx(), size.height / 2)
                        if (won) drawCircle(c.accent, 4.5.dp.toPx(), at) else drawCircle(c.accent, 4.dp.toPx(), at, style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        MoneyGo(stringResource(R.string.vd_forget), onClick = onForget)
    }
    if (!last) HorizontalDivider(color = c.border)
}

private const val CHANGES = 8
private const val TRIALS = 5
private const val LESSONS = 5
