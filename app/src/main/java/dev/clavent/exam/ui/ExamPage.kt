package dev.clavent.exam.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.exam.ExamDoc
import dev.clavent.exam.ExamRules
import dev.clavent.exam.Sitting
import dev.clavent.exam.Subject
import dev.clavent.ui.settings.PlainSwitch
import dev.clavent.ui.settings.compactCount
import dev.clavent.ui.settings.durationText
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

private const val SECOND = 1_000L

/** What the page can do. */
internal class ExamActs(
    val start: () -> Unit = {},
    val stop: () -> Unit = {},
    val auto: (Boolean) -> Unit = {},
)

/** Defterim → Sınavım (ADR-0115): what each version could do, judged by the phone. */
@Composable
fun ExamPage(app: ClaventApp) {
    val doc by app.exam.doc.collectAsState()
    val halt by app.exam.halt.collectAsState()
    LaunchedEffect(Unit) { app.exam.open() }
    ExamView(doc, halt, ExamActs({ app.exam.start() }, { app.exam.stop() }, { app.exam.auto(it) }))
}

@Composable
internal fun ExamView(
    doc: ExamDoc,
    halt: String?,
    acts: ExamActs,
) = Column(Modifier.fillMaxWidth()) {
    val now = doc.now
    val last = doc.done.lastOrNull()
    when {
        now != null -> {
            MoneyHeadline(stringResource(R.string.exam_now_head, now.marks.size, Subject.entries.size))
            MoneyText(halt ?: now.next?.let { stringResource(R.string.exam_now_text, stringResource(it.title())) }.orEmpty())
        }
        last != null -> {
            MoneyHeadline(headline(last))
            changes(doc.done, last).forEach { MoneyText(it) }
        }
        else -> {
            MoneyHeadline(stringResource(R.string.exam_first_head))
            MoneyText(stringResource(R.string.exam_first_text))
        }
    }
    ExamGrid(doc.done, now, Modifier.padding(top = Space.lg))
    if (now != null) {
        CpButton(stringResource(R.string.exam_stop), acts.stop, Modifier.fillMaxWidth().padding(top = Space.lg), primary = false)
    } else {
        CpButton(stringResource(if (last == null) R.string.exam_start else R.string.exam_again), acts.start, Modifier.fillMaxWidth().padding(top = Space.lg))
    }
    MoneyNote(stringResource(R.string.exam_cost))
    Column(Modifier.padding(top = Space.lg)) {
        PlainSwitch(stringResource(R.string.exam_auto), stringResource(R.string.exam_auto_text), doc.auto, last = true, onChange = acts.auto)
    }
    (now ?: last)?.let { About(it) }
}

@Composable
private fun headline(s: Sitting): String =
    when {
        s.counted == 0 -> stringResource(R.string.exam_done_none)
        s.good == Subject.entries.size -> stringResource(R.string.exam_done_all)
        else -> stringResource(R.string.exam_done_head, s.good, s.counted)
    }

@Composable
private fun changes(
    done: List<Sitting>,
    last: Sitting,
): List<String> {
    if (last.counted == 0) return emptyList()
    val c = ExamRules.change(done, last) ?: return listOf(stringResource(R.string.exam_only))
    val fell = c.fell.map { stringResource(it.title()) }
    val rose = c.rose.map { stringResource(it.title()) }
    return listOfNotNull(
        if (fell.isEmpty()) null else stringResource(R.string.exam_fell, fell.joinToString()),
        if (rose.isEmpty()) null else stringResource(R.string.exam_rose, rose.joinToString()),
        if (fell.isEmpty() && rose.isEmpty()) stringResource(R.string.exam_same) else null,
        if (c.sameModel) null else stringResource(R.string.exam_other_model),
    )
}

@Composable
private fun About(s: Sitting) =
    MoneySection(stringResource(R.string.exam_sat)) {
        MoneyLine(stringResource(R.string.exam_version), s.version)
        MoneyLine(stringResource(R.string.exam_model), s.model.substringAfter('/'))
        MoneyLine(stringResource(R.string.exam_time), amount = durationText(s.seconds * SECOND))
        MoneyLine(stringResource(R.string.exam_tokens), amount = compactCount(s.tokens), last = true)
    }

@StringRes
internal fun Subject.title(): Int =
    when (this) {
        Subject.SUM -> R.string.exam_sum
        Subject.CHAIN -> R.string.exam_chain
        Subject.MISSING -> R.string.exam_missing
        Subject.TRAP -> R.string.exam_trap
        Subject.RISE -> R.string.exam_rise
        Subject.LATEST -> R.string.exam_latest
        Subject.WRITE -> R.string.exam_write
        Subject.LONG -> R.string.exam_long
        Subject.JOIN -> R.string.exam_join
        Subject.PHONE -> R.string.exam_phone
    }
