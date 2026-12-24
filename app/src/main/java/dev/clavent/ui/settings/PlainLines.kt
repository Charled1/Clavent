package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneySection
import dev.clavent.ui.futures.VadeliSwitch
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.NumberWord
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.SliderStops
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.WordSentence
import dev.clavent.ui.theme.searchAnchor

/*
 * The lines of a plain settings page: flush with its text, a hairline between them. They are the shared lines of the
 * app plus the place a settings search lands on.
 */

/** How strongly a line shows that cannot be used now. */
private const val OFF_LIMITS = 0.6f

/** The page's opening sentence, its changeable words in place. */
@Composable
internal fun PageSaid(
    said: List<Said>,
    modifier: Modifier = Modifier,
) = WordSentence(
    inOneBreath(said),
    said.map { it.word },
    MaterialTheme.typography.headlineSmall,
    modifier.padding(top = Space.md, bottom = Space.sm),
    color = Cp.colors.labelPrimary,
)

/** [text] and its changeable word as one sentence of the opening. */
internal fun said(
    text: String,
    word: String,
    onWord: () -> Unit,
) = Said(text, SentenceWord(word, onWord))

/** The whole line is one switch. */
@Composable
internal fun PlainSwitch(
    title: String,
    detail: String?,
    on: Boolean,
    enabled: Boolean = true,
    last: Boolean = false,
    onChange: (Boolean) -> Unit,
) {
    Column(Modifier.searchAnchor(title).alpha(if (enabled) 1f else OFF_LIMITS)) {
        VadeliSwitch(title, detail, on, enabled, onChange)
        if (!last) HorizontalDivider(color = Cp.colors.border)
    }
}

/** A name, what it is set to, and one quiet action; the whole line does the same. */
@Composable
internal fun PlainLine(
    title: String,
    detail: String? = null,
    action: String? = null,
    last: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Column(Modifier.searchAnchor(title)) {
        MoneyLine(title, detail, action = action, onAction = { onClick?.invoke() }, onClick = onClick, last = last)
    }
}

/** Something with a switch of its own: its name and what it is open it, the switch turns it on and off. No switch: it cannot be used. */
@Composable
internal fun PlainOpenSwitch(
    title: String,
    detail: String?,
    on: Boolean?,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit = {},
    onOpen: () -> Unit,
) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().searchAnchor(title).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(role = Role.Button, onClick = onOpen).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        if (on != null) {
            CpSwitch(on, onChange, Modifier.padding(start = Space.md).semantics { contentDescription = title }, enabled = enabled)
        }
    }
}

/** How something stands: its name, its state (coloured when it needs the user), a quiet word on it, one way to mend it. */
@Composable
internal fun PlainState(
    title: String,
    state: String,
    warn: Boolean,
    detail: String? = null,
    action: String? = null,
    last: Boolean = false,
    onAction: () -> Unit = {},
) {
    val c = Cp.colors
    val tap = if (action != null) Modifier.clickable(role = Role.Button, onClick = onAction) else Modifier
    // With large text the word would squeeze the sentence into a thin column, so it goes under it.
    val under = LocalDensity.current.fontScale >= 1.3f
    Column(Modifier.searchAnchor(title)) {
        Row(Modifier.fillMaxWidth().then(tap).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                Text(state, style = MaterialTheme.typography.bodySmall, color = if (warn) c.warn else c.labelSecondary)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
                if (action != null && under) MoneyGo(action, Modifier, onClick = onAction)
            }
            if (action != null && !under) MoneyGo(action, onClick = onAction)
        }
        if (!last) HorizontalDivider(color = c.border)
    }
}

/** A line that leads to another page; under its name what is there or how it stands. */
@Composable
internal fun PlainDoor(
    title: String,
    detail: String? = null,
    last: Boolean = false,
    onClick: () -> Unit,
) {
    Column(Modifier.searchAnchor(title)) { DoorLine(title, detail, last = last, onClick = onClick) }
}

/** A name with its number on the right and the slider that changes it. */
@Composable
internal fun PlainSlider(
    title: String,
    value: Int,
    range: IntRange,
    step: Int = 1,
    detail: String? = null,
    note: String? = null,
    enabled: Boolean = true,
    last: Boolean = false,
    onValue: (Int) -> Unit,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth().searchAnchor(title).padding(top = Space.md, bottom = Space.xs)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) c.labelPrimary else c.labelCaption)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
            NumberWord(title, value, SliderStops(range, step), enabled, onValue)
        }
        CpSlider(value, range, step, enabled, onValue)
        if (note != null) Text(note, Modifier.padding(bottom = Space.sm), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
    }
    if (!last) HorizontalDivider(color = c.border)
}

/** A line whose action cannot be taken back: it says what will happen and asks first. */
@Composable
internal fun PlainAsk(
    title: String,
    message: String,
    action: String,
    detail: String? = null,
    last: Boolean = false,
    onConfirm: () -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    PlainLine(title, detail, action, last) { asking = true }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    asking = false
                    onConfirm()
                }) { Text(action, color = Cp.colors.error) }
            },
            dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

/** A part of the page under its own name. */
@Composable
internal fun PlainSection(
    title: String,
    sentence: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.searchAnchor(title)) { MoneySection(title, sentence, content) }
}

/** A name and what it is set to; the other ways open right under it. */
@Composable
internal fun PlainPick(
    title: String,
    choices: List<String>,
    chosen: Int,
    detail: String? = null,
    last: Boolean = false,
    onPick: (Int) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.searchAnchor(title)) {
        MoneyLine(title, detail, action = choices.getOrNull(chosen), onAction = { open = !open }, onClick = { open = !open }, last = true)
        if (open) {
            WordChoices(choices, chosen, Modifier.padding(start = Space.lg)) {
                open = false
                onPick(it)
            }
        }
        if (!last) HorizontalDivider(color = Cp.colors.border)
    }
}

/** The things that can be done here, as quiet words side by side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlainActs(content: @Composable () -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) { content() }
