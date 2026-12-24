package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.health.DoseState
import dev.clavent.health.EntryType
import dev.clavent.health.HealthBook
import dev.clavent.health.HealthEntry
import dev.clavent.health.LabAnswers
import dev.clavent.health.LabDraft
import dev.clavent.health.LabParse
import dev.clavent.health.LabResult
import dev.clavent.health.LabRow
import dev.clavent.health.Med
import dev.clavent.health.MedSchedule
import dev.clavent.health.rhythm
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SectionHeader
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The folders of Health › Dosya (ADR-0045 slices 3-4, mockup round 2). */
enum class HealthFolder(val title: Int) {
    LABS(R.string.health_folder_labs),
    MEDS(R.string.health_folder_meds),
    REPORTS(R.string.health_folder_reports),
    COMPLAINTS(R.string.health_folder_complaints),
    NOTES(R.string.health_folder_notes),
    QUESTIONS(R.string.health_folder_questions),
    ;

    val entryType
        get() =
            when (this) {
                REPORTS -> EntryType.REPORT
                COMPLAINTS -> EntryType.COMPLAINT
                NOTES -> EntryType.DOCTOR_NOTE
                QUESTIONS -> EntryType.QUESTION
                else -> null
            }
}

private class FileData(
    val meds: List<Med>,
    val doses: List<dev.clavent.health.DoseLog>,
    val entries: List<HealthEntry>,
    val labs: List<LabResult>,
    val drafts: List<LabDraft>,
)

private val DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val HM = DateTimeFormatter.ofPattern("HH:mm")

private fun day(
    ms: Long,
    zone: ZoneId,
) = DAY.format(Instant.ofEpochMilli(ms).atZone(zone))

@Composable
fun FilesTab(
    app: ClaventApp,
    folder: HealthFolder?,
    zone: ZoneId,
    onLab: (String) -> Unit,
    onDoctor: () -> Unit,
    onFolder: (HealthFolder?) -> Unit,
) {
    val book = app.healthBook
    val tick by book.changes().collectAsState(0L)
    val data by produceState<FileData?>(null, tick) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val now = System.currentTimeMillis()
                    FileData(book.meds(), book.doses(now - 31 * 86_400_000L, now + 86_400_000L), book.entries(null, 0, now + 60_000L), book.labs(), book.drafts())
                }.getOrNull()
            }
    }
    val d = data ?: return
    if (folder == null) {
        Folders(d, onDoctor, onFolder)
        return
    }
    GroupCard { SettingsRow(stringResource(R.string.health_back_to_files), icon = CpIcons.ArrowBack, divider = false) { onFolder(null) } }
    SectionHeader(stringResource(folder.title))
    when (folder) {
        HealthFolder.LABS -> {
            val named by app.labAnswers.version.collectAsState()
            val answers = remember(named) { app.labAnswers.read() }
            Labs(book, d, zone, answers, { app.labAnswers.write(it) }, onLab)
        }
        HealthFolder.MEDS -> Meds(d, zone)
        else -> Entries(book, folder.entryType!!, d.entries.filter { it.type == folder.entryType }, zone)
    }
}

@Composable
private fun Folders(
    d: FileData,
    onDoctor: () -> Unit,
    onFolder: (HealthFolder?) -> Unit,
) {
    GroupCard {
        HealthFolder.entries.forEachIndexed { i, f ->
            val status =
                when (f) {
                    HealthFolder.LABS ->
                        if (d.drafts.isNotEmpty()) {
                            pluralStringResource(R.plurals.health_drafts_waiting, d.drafts.size, d.drafts.size)
                        } else {
                            pluralStringResource(R.plurals.health_entries, d.labs.size, d.labs.size)
                        }
                    HealthFolder.MEDS -> pluralStringResource(R.plurals.health_entries, d.meds.size, d.meds.size)
                    else -> d.entries.count { it.type == f.entryType }.let { pluralStringResource(R.plurals.health_entries, it, it) }
                }
            SettingsRow(
                stringResource(f.title),
                status = status,
                icon = if (f == HealthFolder.LABS) CpIcons.Chart else if (f == HealthFolder.MEDS) CpIcons.Clock else CpIcons.Notebook,
                statusTone = if (f == HealthFolder.LABS && d.drafts.isNotEmpty()) Cp.colors.warn else Cp.colors.labelSecondary,
                divider = i < HealthFolder.entries.lastIndex,
            ) { onFolder(f) }
        }
    }
    GroupCard(Modifier.padding(top = Space.md)) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(R.string.health_doctor), fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
            Text(stringResource(R.string.health_doctor_desc), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
            CpButton(stringResource(R.string.health_doctor_open), onDoctor, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Labs(
    book: HealthBook,
    d: FileData,
    zone: ZoneId,
    answers: LabAnswers,
    onAnswers: (LabAnswers) -> Unit,
    onLab: (String) -> Unit,
) {
    d.drafts.forEach { DraftEditor(book, it, zone) }
    if (d.labs.isEmpty()) {
        if (d.drafts.isEmpty()) Text(stringResource(R.string.health_labs_empty), Modifier.padding(Space.lg), color = Cp.colors.labelSecondary)
        return
    }
    var byDay by rememberSaveable { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpFilterChip(!byDay, { byDay = false }, stringResource(R.string.health_labs_by_test))
        CpFilterChip(byDay, { byDay = true }, stringResource(R.string.health_labs_by_day))
    }
    if (!byDay) {
        LabLines(d.labs, answers, zone, onAnswers, onLab)
        return
    }
    d.labs.groupBy { day(it.takenAt, zone) }.toSortedMap(compareByDescending { LabSort.key(it) }).forEach { (date, rows) ->
        Group(date + (rows.first().source.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")) {
            rows.forEach { l ->
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.test, color = Cp.colors.labelPrimary)
                        if (l.rangeText.isNotEmpty()) Text("ref ${l.rangeText}", style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${l.valueText} ${l.unit}".trim(), fontWeight = FontWeight.SemiBold, color = Cp.colors.labelPrimary)
                        when (l.side()) {
                            -1 -> Text(stringResource(R.string.health_lab_below), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
                            1 -> Text(stringResource(R.string.health_lab_above), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
                            0 -> Text(stringResource(R.string.health_lab_inside), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

/** dd.MM.yyyy → yyyyMMdd so groups sort newest first. */
private object LabSort {
    fun key(d: String) = d.split('.').reversed().joinToString("")
}

/** The approval table: every cell editable, unsure rows yellow; nothing becomes a result before "Onayla". */
@Composable
private fun DraftEditor(
    book: HealthBook,
    draft: LabDraft,
    zone: ZoneId,
) {
    val scope = rememberCoroutineScope()
    val rows = remember(draft.id) { mutableStateListOf<LabRow>().apply { addAll(draft.rows) } }
    SectionHeader(stringResource(R.string.health_lab_draft_title, day(draft.takenAt, zone)) + (draft.source.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""))
    if (rows.any { it.unsure }) {
        Text(
            stringResource(R.string.health_lab_unsure_hint),
            Modifier.fillMaxWidth().clip(Radius.md).background(Cp.colors.warnSoft).padding(Space.md),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.onWarnSoft,
        )
    }
    rows.forEachIndexed { i, r ->
        Column(
            Modifier.fillMaxWidth().padding(top = Space.xs).clip(Radius.lg).background(if (r.unsure) Cp.colors.warnSoft else Cp.colors.bgLayer1).padding(Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Cell(r.test, R.string.health_lab_col_test, Modifier.weight(1.4f)) { rows[i] = r.copy(test = it, unsure = false) }
                Cell(r.valueText, R.string.health_lab_col_value, Modifier.weight(1f)) { rows[i] = r.copy(valueText = it, unsure = false) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Cell(r.unit, R.string.health_lab_col_unit, Modifier.weight(1f)) { rows[i] = r.copy(unit = it, unsure = false) }
                Cell(r.rangeText, R.string.health_lab_col_range, Modifier.weight(1.4f)) { rows[i] = r.copy(rangeText = it, unsure = false) }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpButton(stringResource(R.string.health_lab_discard), { scope.launch(Dispatchers.IO) { runCatching { book.deleteDraft(draft.id) } } }, Modifier.weight(1f), primary = false)
        CpButton(stringResource(R.string.health_lab_confirm), {
            val confirmed = rows.filter { it.test.isNotBlank() && it.valueText.isNotBlank() }.map { LabParse.result(it, draft.takenAt, draft.source) }
            scope.launch(Dispatchers.IO) {
                runCatching {
                    book.saveLabs(confirmed)
                    book.deleteDraft(draft.id)
                }
            }
        }, Modifier.weight(1f))
    }
}

@Composable
private fun Cell(
    value: String,
    label: Int,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(value, onChange, modifier, singleLine = true, label = { Text(stringResource(label)) }, textStyle = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Meds(
    d: FileData,
    zone: ZoneId,
) {
    if (d.meds.isEmpty()) {
        Text(stringResource(R.string.health_no_meds), Modifier.padding(Space.lg), color = Cp.colors.labelSecondary)
        return
    }
    val now = System.currentTimeMillis()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    GroupCard {
        d.meds.forEach { m ->
            val end = m.end
            val ended = end != null && end.isBefore(today)
            Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${m.name} ${m.dose}", Modifier.weight(1f), color = if (ended) Cp.colors.labelTertiary else Cp.colors.labelPrimary, fontWeight = FontWeight.SemiBold)
                    if (ended) {
                        Text(stringResource(R.string.health_med_ended), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                    } else {
                        MedSchedule.adherence(m, d.doses, now - 30 * 86_400_000L, now, zone)?.let {
                            Text(stringResource(R.string.health_adherence, it), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
                        }
                    }
                }
                Text(
                    rhythm(LocalContext.current, m.frequency) + " · " + m.times.joinToString(", ") { HM.format(it) } + (m.note?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
                if (!ended) {
                    val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
                    val doses = MedSchedule.dues(m, start, start + 86_400_000L, zone)
                    if (doses.isNotEmpty()) {
                        val labels = DoseState.entries.associateWith { doseLabel(it) }
                        Text(
                            doses.joinToString("  ") { due -> HM.format(Instant.ofEpochMilli(due).atZone(zone)) + " " + labels.getValue(MedSchedule.state(m.id, due, d.doses, now)) },
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun doseLabel(s: DoseState) =
    stringResource(
        when (s) {
            DoseState.UPCOMING -> R.string.health_dose_upcoming
            DoseState.DUE -> R.string.health_dose_due
            DoseState.TAKEN -> R.string.health_dose_taken
            DoseState.SKIPPED -> R.string.health_dose_skipped
            DoseState.MISSED -> R.string.health_dose_missed
        },
    )

@Composable
private fun Entries(
    book: HealthBook,
    type: EntryType,
    list: List<HealthEntry>,
    zone: ZoneId,
) {
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<HealthEntry?>(null) }
    if (list.isEmpty()) Text(stringResource(R.string.health_entries_empty), Modifier.padding(Space.lg), color = Cp.colors.labelSecondary)
    if (list.isNotEmpty()) {
        GroupCard {
            list.forEach { e ->
                Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(e.title, Modifier.weight(1f), color = Cp.colors.labelPrimary, fontWeight = FontWeight.SemiBold)
                        Text(day(e.at, zone), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                    }
                    e.body?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (type == EntryType.COMPLAINT) {
                            Text(
                                e.endedAt?.let { stringResource(R.string.health_complaint_ended, day(it, zone)) } ?: stringResource(R.string.health_complaint_ongoing),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (e.endedAt == null) Cp.colors.warn else Cp.colors.labelTertiary,
                            )
                            if (e.endedAt == null) {
                                TextButton({ scope.launch(Dispatchers.IO) { runCatching { book.saveEntry(e.copy(endedAt = System.currentTimeMillis())) } } }) {
                                    Text(stringResource(R.string.health_complaint_end))
                                }
                            }
                        } else {
                            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        }
                        TextButton({ deleting = e }) { Text(stringResource(R.string.health_delete), color = Cp.colors.error) }
                    }
                }
            }
        }
    }
    CpButton(stringResource(R.string.health_add), { adding = true }, Modifier.fillMaxWidth().padding(top = Space.sm), primary = false)
    if (adding) AddEntryDialog(type, onDismiss = { adding = false }) { title, body ->
        scope.launch(Dispatchers.IO) { runCatching { book.saveEntry(HealthEntry(type = type, at = System.currentTimeMillis(), title = title, body = body)) } }
        adding = false
    }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.health_note_delete_title)) },
            text = { Text(e.title) },
            confirmButton = {
                TextButton({
                    scope.launch(Dispatchers.IO) { runCatching { book.deleteEntry(e.id) } }
                    deleting = null
                }) { Text(stringResource(R.string.health_delete), color = Cp.colors.error) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.health_close)) } },
        )
    }
}

@Composable
private fun AddEntryDialog(
    type: EntryType,
    onDismiss: () -> Unit,
    onSave: (String, String?) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    val folder =
        stringResource(
            when (type) {
                EntryType.COMPLAINT -> R.string.health_folder_complaints
                EntryType.REPORT -> R.string.health_folder_reports
                EntryType.QUESTION -> R.string.health_folder_questions
                else -> R.string.health_folder_notes
            },
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.health_entry_add_title, folder)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.health_entry_title)) })
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text(stringResource(R.string.health_entry_body)) })
            }
        },
        confirmButton = { TextButton({ onSave(title.trim(), body.trim().ifEmpty { null }) }, enabled = title.isNotBlank()) { Text(stringResource(R.string.health_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.health_close)) } },
    )
}
