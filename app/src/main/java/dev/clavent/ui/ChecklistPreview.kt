package dev.clavent.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.*
import dev.clavent.checklist.Checklist
import dev.clavent.ui.theme.*

@Composable
internal fun ChecklistPreview(
    items: List<Checklist>,
    onNew: () -> Unit,
    actions: (Checklist) -> ChecklistCardActions,
    save: (Checklist, String) -> Boolean,
    dictate: ((String) -> Unit) -> Unit = {},
) {
    var selected by remember { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    val current = items.find { it.id == selected } ?: items.firstOrNull { !listDone(it.content) } ?: items.firstOrNull()
    if (current == null) {
        MoneyHeadline(stringResource(R.string.checklist_empty))
        MoneyGo(stringResource(R.string.checklist_new), Modifier, onClick = onNew)
        return
    }
    val act = actions(current)
    val lines = remember(current.content) { checklistLines(current.content) }
    val left = lines.count { it.done == false }
    val c = Cp.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(current.title, Modifier.weight(1f).clickable(onClick = act.onEdit), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
        CpIconButton(CpIcons.Plus, stringResource(R.string.checklist_new), onNew, tint = c.accentText)
        ChecklistMenu(act)
    }
    MoneyHeadline(
        when {
            lines.none { it.done != null } -> stringResource(R.string.lists_plain, lines.size)
            left == 0 -> stringResource(R.string.lists_finished)
            left == 1 -> stringResource(R.string.lists_one)
            else -> stringResource(R.string.lists_left, left)
        },
    )
    lines.forEachIndexed { index, line ->
        val done = line.done
        val tap =
            if (done == null) {
                Modifier.clickable(onClick = act.onEdit)
            } else {
                Modifier
                    .semantics {
                        contentDescription = line.text
                        role = Role.Checkbox
                        toggleableState = ToggleableState(done)
                    }
                    .clickable {
                        selected = current.id
                        save(current, toggleLine(current.content, index))
                    }
            }
        Row(
            Modifier.fillMaxWidth().then(tap).heightIn(min = Space.touch).padding(vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            if (done != null) {
                Canvas(Modifier.size(23.dp)) {
                    if (done) {
                        drawCircle(c.success)
                        val path =
                            Path().apply {
                                moveTo(size.width * .24f, size.height * .51f)
                                lineTo(size.width * .43f, size.height * .7f)
                                lineTo(size.width * .76f, size.height * .32f)
                            }
                        drawPath(path, c.bgBase, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    } else {
                        drawCircle(c.labelTertiary, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.5.dp.toPx()))
                    }
                }
            }
            Text(
                line.text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (done == true) c.labelTertiary else c.labelPrimary,
                textDecoration = if (done == true) TextDecoration.LineThrough else null,
            )
        }
        HorizontalDivider(color = c.border)
    }
    val (finished, other) = items.filterNot { it.id == current.id }.partition { listDone(it.content) }

    @Composable fun link(list: Checklist) {
        val progress = checklistProgress(checklistLines(list.content))
        MoneyLine(
            list.title,
            progress?.let { stringResource(R.string.checklist_progress, it.first, it.second) },
            action = stringResource(R.string.lists_open),
            onAction = { selected = list.id },
            onClick = { selected = list.id },
        )
    }
    Spacer(Modifier.height(Space.lg))
    other.forEach { link(it) }
    if (finished.isNotEmpty()) {
        MoneyLine(
            stringResource(R.string.lists_done, finished.size),
            action = stringResource(if (expanded) R.string.lists_hide else R.string.lists_show),
            onAction = { expanded = !expanded },
        )
        if (expanded) finished.forEach { link(it) }
    }
    key(current.id) {
        AddItem(current, dictate) {
            selected = current.id
            save(current, it)
        }
    }
}

@Composable
private fun AddItem(
    list: Checklist,
    dictate: ((String) -> Unit) -> Unit,
    save: (String) -> Boolean,
) {
    var input by remember { mutableStateOf("") }
    var voiceError by remember { mutableStateOf(false) }
    val next = appendItem(list.content, input)

    fun add() {
        if (next != null && save(next)) input = ""
    }
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(top = Space.xl), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            input, { input = it }, Modifier.weight(1f), singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.labelPrimary), cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            decorationBox = { field ->
                Box {
                    if (input.isEmpty()) Text(stringResource(R.string.lists_add), color = c.labelTertiary)
                    field()
                }
            },
        )
        CpIconButton(CpIcons.Mic, stringResource(R.string.lists_voice), {
            voiceError =
                runCatching {
                    dictate { input = listOf(input, it).joinToString(" ").trim() }
                }.isFailure
        }, tint = c.labelSecondary)
        CpIconButton(
            CpIcons.ArrowUp,
            stringResource(R.string.checklist_append),
            ::add,
            tint = if (next == null) c.labelTertiary else c.accentText,
        )
    }
    HorizontalDivider(color = c.borderStrong)
    if (input.isNotBlank() && next == null) MoneyNote(stringResource(R.string.lists_full))
    if (voiceError) MoneyNote(stringResource(R.string.lists_voice_error))
}
