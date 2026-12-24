package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor

/*
 * What a tapped word of a settings sentence opens (maketler-13): one question from the bottom of the screen, its ways,
 * and what a way means. The page behind it stays as it was.
 */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = Cp.colors.bgLayer1,
) { AskBody(title, content) }

/** The inside of an [AskSheet]. */
@Composable
internal fun AskBody(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xl)) {
    Text(
        title,
        Modifier.padding(bottom = Space.sm).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = Cp.colors.labelPrimary,
    )
    content()
}

/** One way the question can go, with what it means under it. */
@Composable
internal fun AskChoice(
    title: String,
    detail: String?,
    chosen: Boolean,
    last: Boolean = false,
    enabled: Boolean = true,
    onPick: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().selectable(chosen, enabled, Role.RadioButton, onClick = onPick).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (chosen) c.accentText else c.labelPrimary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        if (chosen) Icon(CpIcons.Check, null, Modifier.padding(start = Space.md).size(20.dp), tint = c.accentText)
    }
    if (!last) HorizontalDivider(color = c.border)
}

/** Something few people need: its name stands in one line and opens what is under it. A search for it or for one of the rows it [holds] finds it open. */
@Composable
internal fun PlainFold(
    title: String,
    detail: String? = null,
    last: Boolean = false,
    holds: List<String> = emptyList(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Cp.colors
    val focus = LocalSettingsFocus.current
    var open by rememberSaveable(title) { mutableStateOf(focus == title || focus in holds) }
    Column(Modifier.searchAnchor(title)) {
        Row(
            Modifier.fillMaxWidth().selectable(open, role = Role.Button) { open = !open }.heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = Space.sm)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
            }
            Icon(if (open) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.padding(start = Space.md).size(18.dp), tint = c.labelTertiary)
        }
        if (open) content()
        if (!last) HorizontalDivider(color = c.border)
    }
}
