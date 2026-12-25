package dev.clavent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.*
import dev.clavent.ui.theme.*
import java.text.DateFormat
import java.util.Date
import dev.clavent.proactive.R as PR

/** Edits live only in this screen, scoped to the original notification and its reply key. */
internal class ReplyEdits {
    private val values = mutableStateMapOf<Pair<String, String?>, String>()

    operator fun get(view: DraftActionView) = values[view.id to view.replyKey].orEmpty()

    operator fun set(
        view: DraftActionView,
        text: String,
    ) {
        values[view.id to view.replyKey] = text
    }
}

@Composable
internal fun DraftsContent(
    drafts: List<DraftActionView>,
    actions: DraftActions,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    executeResults: Map<String, String> = emptyMap(),
    replies: ReplyEdits = remember { ReplyEdits() },
) {
    val c = Cp.colors
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = c.labelPrimary)
            Text(stringResource(R.string.replies_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
            CpIconButton(CpIcons.Sliders, stringResource(PR.string.draft_settings), onOpenSettings, tint = c.accentText)
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = Space.page, vertical = Space.sm)) {
            item {
                MoneyHeadline(
                    when (drafts.size) {
                        0 -> stringResource(PR.string.drafts_empty)
                        1 -> stringResource(R.string.replies_single)
                        else -> stringResource(R.string.replies_count, drafts.size)
                    },
                )
                if (drafts.any { it.replyKey != null }) MoneyText(stringResource(R.string.replies_safe))
                Spacer(Modifier.height(Space.md))
            }
            items(drafts, key = { it.id }) { view ->
                ReplyLine(view, actions, replies, executeResults[view.id])
                HorizontalDivider(color = c.border)
            }
            if (drafts.isNotEmpty()) {
                item {
                    MoneyGo(stringResource(PR.string.draft_dismiss_all), Modifier, onClick = actions.onDismissAll)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyLine(
    view: DraftActionView,
    actions: DraftActions,
    replies: ReplyEdits,
    result: String?,
) {
    val c = Cp.colors
    var details by remember(view.id) { mutableStateOf(false) }
    val locale = LocalContext.current.resources.configuration.locales[0]
    val date = view.createdAt?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(it)) }
    val text = replies[view]
    // The message itself is already on the page; its wrapped source would only say it twice.
    val source = view.sourceWrapped.takeIf { view.incoming == null }
    val reply = view.replyFor(text)
    Column(Modifier.fillMaxWidth().padding(vertical = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(view.title, style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        Text(
            listOfNotNull(date, stringResource(kindLabelRes(view.kind))).joinToString(", "),
            color = c.labelTertiary,
            style = MaterialTheme.typography.bodySmall,
        )
        view.callNumber?.takeUnless { it == view.title }?.let { MoneyText(it) }
        view.incoming?.let { message ->
            Text(
                message,
                Modifier.fillMaxWidth(.88f).wrapContentWidth(Alignment.Start)
                    .background(c.bgLayer2, RoundedCornerShape(4.dp, 18.dp, 18.dp, 18.dp))
                    .padding(horizontal = Space.md, vertical = Space.sm),
                color = c.labelSecondary,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        if (view.replyKey != null) {
            BasicTextField(
                text,
                { replies[view] = it },
                Modifier.align(Alignment.End).fillMaxWidth(.88f)
                    .border(1.5.dp, c.accent, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
                    .heightIn(min = Space.touch).padding(horizontal = Space.md, vertical = Space.md),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.labelPrimary),
                cursorBrush = SolidColor(c.accent),
                decorationBox = { field ->
                    Box {
                        if (text.isEmpty()) Text(stringResource(R.string.replies_hint), color = c.labelTertiary)
                        field()
                    }
                },
            )
        }
        if (result != null) Text(result, style = MaterialTheme.typography.bodySmall, color = c.warn)
        val showPrompt = view.replyKey == null && view.callNumber == null && view.reminderStart == null
        if (details || showPrompt) {
            view.prompt?.let { prompt ->
                MoneyText(prompt)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    MoneyGo(stringResource(PR.string.proactive_open_chat), Modifier) { actions.onOpen(view) }
                    MoneyGo(stringResource(PR.string.draft_edit), Modifier) { actions.onEdit(view) }
                }
            }
        }
        if (details) {
            source?.let {
                MoneyNote(stringResource(PR.string.draft_source_label))
                MoneyText(it)
            }
        }
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Space.md, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (source != null || (!showPrompt && view.prompt != null)) {
                MoneyGo(stringResource(if (details) R.string.replies_less else R.string.replies_more), Modifier) { details = !details }
            }
            MoneyGo(stringResource(R.string.replies_skip), Modifier) { actions.onDismiss(view) }
            if (view.callNumber != null) CpButton(stringResource(PR.string.proactive_call_back), { actions.onCallBack(view) }, primary = false)
            if (view.replyKey != null) {
                val send = stringResource(R.string.replies_send)
                CpButton(
                    send,
                    { if (reply != null) actions.onExecute(view, reply) },
                    Modifier.semantics { contentDescription = send },
                    enabled = reply != null,
                )
            } else if (view.reminderStart != null) {
                CpButton(stringResource(PR.string.draft_reminder_create), { actions.onExecute(view, "") })
            }
        }
    }
}
