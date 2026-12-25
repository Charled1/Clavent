package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.engine.SubagentTemplateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** What the notebook counts; a count left null could not be read. */
internal data class NotebookUi(
    val turns: Int = 0,
    val tokens: Long = 0,
    /** The last day's actions and how many of them were refused. */
    val done: AuditSummary = AuditSummary(0, 0, 0),
    val memories: Int? = null,
    val gaps: Int = 0,
    val tools: Int = 0,
    /** Tools it wrote that wait for the user's yes. */
    val waiting: Int = 0,
    val helpers: Int = 0,
    /** The last exam: how many went right of how many; null before the first. */
    val exam: Pair<Int, Int>? = null,
)

/** Defterim (maketler-13): what the helper did, learned, could not do and spent. None of it is a setting. */
@Composable
internal fun NotebookPage(
    app: ClaventApp,
    resumed: Int,
    onPage: (SettingsPage) -> Unit,
) {
    val context = LocalContext.current
    val read by produceState<NotebookUi?>(null, resumed) {
        value =
            withContext(Dispatchers.IO) {
                val (turns, tokens) = app.usage.day(LocalDate.now())
                val shelves = app.ownTools.store.all()
                NotebookUi(
                    turns = turns,
                    tokens = tokens,
                    done = auditSummary(runCatching { File(context.filesDir, "logs/audit.log").readLines() }.getOrDefault(emptyList()), Instant.now()),
                    memories = runCatching { app.userMemory.all().size }.getOrNull(),
                    gaps = app.gaps.all().size,
                    tools = shelves.count { it.live != null && it.on },
                    waiting = shelves.count { it.waiting != null },
                    helpers = SubagentTemplateStore(context.filesDir).all().size,
                    exam = app.exam.last()?.let { it.good to it.counted },
                )
            }
    }
    NotebookView(read ?: return, onPage)
}

@Composable
internal fun NotebookView(
    ui: NotebookUi,
    onPage: (SettingsPage) -> Unit,
) = Column(Modifier.fillMaxWidth()) {
    MoneyHeadline(if (ui.turns == 0) stringResource(R.string.book_none) else pluralStringResource(R.plurals.book_today, ui.turns, ui.turns))
    PlainDoor(
        stringResource(SettingsPage.WHAT_DID_I_DO.title),
        if (ui.done.total == 0) stringResource(R.string.security_audit_empty) else stringResource(R.string.book_did, ui.done.total, ui.done.refused),
    ) { onPage(SettingsPage.WHAT_DID_I_DO) }
    PlainDoor(stringResource(R.string.book_learned), ui.memories?.let { pluralStringResource(R.plurals.apps_memory_records, it, it) }) { onPage(SettingsPage.MEMORY) }
    PlainDoor(
        stringResource(R.string.book_gaps),
        if (ui.gaps == 0) stringResource(R.string.book_no_gaps) else pluralStringResource(R.plurals.book_gap_count, ui.gaps, ui.gaps),
    ) { onPage(SettingsPage.GAPS) }
    if (ui.waiting > 0) {
        PlainState(
            stringResource(SettingsPage.OWN_TOOLS.title),
            pluralStringResource(R.plurals.book_tools_waiting, ui.waiting, ui.waiting),
            warn = true,
            action = stringResource(R.string.vd_look),
        ) { onPage(SettingsPage.OWN_TOOLS) }
    } else {
        PlainDoor(
            stringResource(SettingsPage.OWN_TOOLS.title),
            if (ui.tools == 0) stringResource(R.string.book_no_tools) else pluralStringResource(R.plurals.book_tools, ui.tools, ui.tools),
        ) { onPage(SettingsPage.OWN_TOOLS) }
    }
    PlainDoor(
        stringResource(SettingsPage.EXAM.title),
        ui.exam?.let { (good, of) -> stringResource(R.string.exam_door, good, of) } ?: stringResource(R.string.exam_door_none),
    ) { onPage(SettingsPage.EXAM) }
    PlainDoor(stringResource(SettingsPage.SUBAGENT_TEMPLATES.title), pluralStringResource(R.plurals.subagent_templates_count, ui.helpers, ui.helpers)) {
        onPage(SettingsPage.SUBAGENT_TEMPLATES)
    }
    PlainDoor(stringResource(R.string.book_archive), stringResource(R.string.archive_search_subtitle)) { onPage(SettingsPage.ARCHIVE_SEARCH) }
    PlainDoor(stringResource(R.string.book_spent), if (ui.tokens == 0L) null else stringResource(R.string.book_tokens, compactCount(ui.tokens)), last = true) {
        onPage(SettingsPage.USAGE)
    }
}
