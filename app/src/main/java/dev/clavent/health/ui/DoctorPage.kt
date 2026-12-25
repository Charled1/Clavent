package dev.clavent.health.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.DoctorPdf
import dev.clavent.health.DoctorSheet
import dev.clavent.health.DoctorSummary
import dev.clavent.health.SheetPart
import dev.clavent.health.SheetRow
import dev.clavent.health.SheetSection
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.UiState
import dev.clavent.ui.theme.errorState
import dev.clavent.ui.theme.loadingBlock
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Everything the page says, read from the phone's own records. */
internal suspend fun readDoctorSheet(
    context: Context,
    app: ClaventApp,
    zone: ZoneId,
): DoctorSheet {
    val now = System.currentTimeMillis()
    val summary =
        DoctorSummary.build(
            app.health,
            app.healthBook,
            app.healthPrefs,
            now,
            zone,
            app.healthDesk.week.desk.state().memory.start,
            app.healthDesk.labAnswers.read(),
        )
    val normals = Normal.METRICS.filter(app.healthPrefs::tracked).mapNotNull { normalOf(it, normalRows(app.health, it, now), now, zone) }
    val from = summary.from
    val trials = app.healthDesk.trials.desk.state().past.filter { it.trial.lastMeasured >= from }.mapNotNull { trialLine(context, it) }
    return DoctorSheet.of(context, summary, normals, zone, trials)
}

/** "Doktora götür": the whole page is read here first, and parts of it can be left out (ADR-0113). */
@Composable
internal fun DoctorPage(
    app: ClaventApp,
    zone: ZoneId,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows by app.health.changes().collectAsState(0L)
    val file by app.healthBook.changes().collectAsState(0L)
    var again by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val sheet by produceState<UiState<DoctorSheet>>(UiState.Loading, rows, file, again) {
        value = withContext(Dispatchers.IO) { UiState.fromResult(runCatching { readDoctorSheet(context, app, zone) }) { false } }
    }
    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(R.string.health_doctor),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            when (val s = sheet) {
                is UiState.Content ->
                    DoctorBody(s.value, failed) { chosen ->
                        failed = false
                        scope.launch {
                            val pdf = withContext(Dispatchers.IO) { runCatching { DoctorPdf.write(context, chosen) }.getOrNull() }
                            failed = pdf == null || runCatching { DoctorPdf.share(context, pdf) }.isFailure
                        }
                    }
                is UiState.Error -> errorState(stringResource(R.string.health_load_failed), { again++ }, stringResource(R.string.health_retry))
                else -> loadingBlock()
            }
        }
    }
}

@Composable
internal fun DoctorBody(
    sheet: DoctorSheet,
    failed: Boolean,
    onShare: (DoctorSheet) -> Unit,
) {
    if (sheet.sections.isEmpty()) {
        MoneyHeadline(stringResource(R.string.health_doctor_empty))
        MoneyText(stringResource(R.string.health_doctor_empty_hint))
        return
    }
    var hidden by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val out = SheetPart.entries.filter { it.name in hidden }.toSet()
    val shown = sheet.without(out)
    MoneyHeadline(stringResource(R.string.health_doctor_ready))
    MoneyText(stringResource(R.string.health_doctor_says))
    Paper(shown, if (choosing) { part -> hidden = hidden + part.name } else null)
    if (failed) Text(stringResource(R.string.health_doctor_failed), style = MaterialTheme.typography.bodySmall, color = Cp.colors.error)
    Row(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.lg), verticalAlignment = Alignment.CenterVertically) {
        CpButton(stringResource(R.string.health_doctor_share), { onShare(shown) }, enabled = shown.sections.isNotEmpty())
        MoneyGo(stringResource(if (choosing) R.string.health_doctor_chosen else R.string.health_doctor_choose), Modifier) { choosing = !choosing }
    }
    MoneyNote(stringResource(R.string.health_doctor_private))
    val left = sheet.sections.filter { it.part in out }
    if (left.isNotEmpty()) {
        MoneySection(stringResource(R.string.health_doctor_left_out)) {
            left.forEachIndexed { i, s ->
                MoneyLine(
                    s.title,
                    action = stringResource(R.string.health_doctor_put_back),
                    onAction = { hidden = hidden - s.part.name },
                    last = i == left.lastIndex,
                )
            }
        }
    }
}

private val PAPER = Color(0xFFFDFCF9)
private val INK = Color(0xFF1D1B26)
private val PALE = Color(0xFF6B667A)
private val RULE = Color(0xFFDDD9E4)
private val CUT = Color(0xFF5B3FD6)

/** Paper is paper in both themes: it shows what the doctor will get. */
@Composable
private fun Paper(
    sheet: DoctorSheet,
    onCut: ((SheetPart) -> Unit)?,
) {
    val small = MaterialTheme.typography.bodySmall
    SelectionContainer(Modifier.padding(vertical = Space.lg)) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(PAPER).padding(horizontal = Space.xl, vertical = Space.xl)) {
            Text(sheet.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = INK)
            Text(sheet.range, style = small, color = PALE)
            sheet.sections.forEach { Section(it, onCut) }
            Text(sheet.footer, Modifier.padding(top = Space.xl), style = small, color = PALE)
        }
    }
}

@Composable
private fun Section(
    s: SheetSection,
    onCut: ((SheetPart) -> Unit)?,
) {
    val small = MaterialTheme.typography.bodySmall
    Row(Modifier.fillMaxWidth().padding(top = Space.lg), verticalAlignment = Alignment.CenterVertically) {
        Text(s.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = INK)
        if (onCut != null) MoneyGo(stringResource(R.string.health_doctor_cut), Modifier.padding(start = Space.md), CUT) { onCut(s.part) }
    }
    s.intro?.let { Text(it, Modifier.padding(vertical = Space.xxs), style = small, color = PALE) }
    s.table.forEach { Line(it) }
    s.lines.forEach { Text(it, Modifier.padding(top = Space.xs), style = small, color = INK) }
}

@Composable
private fun Line(r: SheetRow) {
    val style = MaterialTheme.typography.bodySmall.copy(fontWeight = if (r.strong) FontWeight.SemiBold else FontWeight.Normal)
    Row(Modifier.fillMaxWidth().padding(vertical = Space.xs)) {
        r.cells.forEachIndexed { i, cell ->
            Text(
                cell,
                Modifier.weight(if (i == 0) FIRST else 1f),
                style = style,
                color = if (r.faint) PALE else INK,
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
            )
        }
    }
    HorizontalDivider(color = RULE)
}

private const val FIRST = 1.8f
