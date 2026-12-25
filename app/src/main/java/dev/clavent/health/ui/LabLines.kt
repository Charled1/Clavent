package dev.clavent.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.EntryType
import dev.clavent.health.HealthEntry
import dev.clavent.health.LabAnswers
import dev.clavent.health.LabHistory
import dev.clavent.health.LabLine
import dev.clavent.health.LabQuestion
import dev.clavent.health.LabResult
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.loadingBlock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A line's own address on this screen. */
internal val LabLine.address: String get() = "$key|$unit"

/** Every test once, with its newest result; a tap opens its years. */
@Composable
internal fun LabLines(
    labs: List<LabResult>,
    answers: LabAnswers,
    zone: ZoneId,
    onAnswers: (LabAnswers) -> Unit,
    onLab: (String) -> Unit,
) {
    val lines = LabHistory.lines(labs, answers)
    LabHistory.question(lines, answers)?.let { q -> SameTest(q) { onAnswers(LabHistory.answer(q, it, answers)) } }
    val day = DateTimeFormatter.ofPattern("d MMMM yyyy", LocalConfiguration.current.locales[0])
    val on = { r: LabResult -> day.format(Instant.ofEpochMilli(r.takenAt).atZone(zone)) }
    if (lines.isNotEmpty()) {
        MoneySection(stringResource(R.string.health_labs_tests)) {
            lines.forEachIndexed { i, l ->
                val side =
                    when (l.last.side()) {
                        -1 -> ", " + stringResource(R.string.health_lab_below)
                        1 -> ", " + stringResource(R.string.health_lab_above)
                        else -> ""
                    }
                MoneyLine(
                    l.name,
                    on(l.last) + side,
                    amount = (l.last.valueText + " " + l.unit).trim(),
                    onClick = { onLab(l.address) },
                    last = i == lines.lastIndex,
                )
            }
        }
    }
    val words = labs.filter { it.value == null }.sortedByDescending { it.takenAt }
    if (words.isEmpty()) return
    MoneySection(stringResource(R.string.health_labs_words)) {
        words.forEachIndexed { i, l -> MoneyLine(l.test, on(l), amount = l.valueText, last = i == words.lastIndex) }
    }
}

/** Two sheets may write one test differently; only the user knows whether it is one. */
@Composable
private fun SameTest(
    q: LabQuestion,
    onAnswer: (Boolean) -> Unit,
) {
    MoneySection(stringResource(R.string.health_labs_same)) {
        MoneyText(stringResource(R.string.health_labs_same_names, q.a.name, q.b.name))
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.health_labs_same_yes), { onAnswer(true) })
            CpButton(stringResource(R.string.health_labs_same_no), { onAnswer(false) }, primary = false)
        }
    }
}

/** Reads one test's line and the open questions for [LabPage]. */
@Composable
internal fun LabRoute(
    app: ClaventApp,
    address: String,
    zone: ZoneId,
    onDoctor: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val book = app.healthBook
    val tick by book.changes().collectAsState(0L)
    val data by produceState<Pair<LabLine?, List<HealthEntry>>?>(null, tick, address) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val line = LabHistory.lines(book.labs(), app.healthDesk.labAnswers.read()).firstOrNull { it.address == address }
                    line to book.entries(EntryType.QUESTION, 0, Long.MAX_VALUE).filter { it.endedAt == null }.reversed()
                }.getOrElse { null to emptyList() }
            }
    }
    val (line, open) = data ?: return loadingBlock()
    if (line == null) {
        // The test was deleted or joined another one meanwhile.
        LaunchedEffect(address) { onBack() }
        return
    }
    LabPage(line, zone, open.map { it.title }, { text, want ->
        scope.launch(Dispatchers.IO) {
            runCatching {
                if (want) {
                    book.saveEntry(HealthEntry(type = EntryType.QUESTION, at = System.currentTimeMillis(), title = text))
                } else {
                    open.filter { it.title == text }.forEach { book.deleteEntry(it.id) }
                }
            }
        }
    }, onDoctor, onBack)
}
