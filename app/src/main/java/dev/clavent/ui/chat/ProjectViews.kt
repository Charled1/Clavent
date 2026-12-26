package dev.clavent.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ProjectStore
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import dev.clavent.ui.theme.Space

/**
 * Tasarım 5 · çekmece A: the Projeler block between the area tiles and the chats. A tap opens a project and its
 * [chats] stand right under it, with a way to a new one; they are nowhere else in the drawer. A long press offers removal.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ProjectSection(
    projects: List<ProjectStore.Project>,
    counts: Map<String, Int>,
    picked: String?,
    onPick: (String) -> Unit,
    onNew: () -> Unit,
    onRemove: (ProjectStore.Project) -> Unit,
    onChatHere: (String) -> Unit,
    chats: @Composable (String) -> Unit,
) {
    Column {
        Text(
            stringResource(R.string.projects_title),
            Modifier.padding(start = Space.sm, top = Space.lg, bottom = Space.xs),
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.labelTertiary,
        )
        projects.forEach { p ->
            val on = p.slug == picked
            Row(
                Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                    .combinedClickable(role = Role.Button, onClick = { onPick(p.slug) }, onLongClick = { onRemove(p) })
                    .padding(horizontal = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Icon(CpIcons.Notebook, null, Modifier.size(18.dp), tint = if (on) Cp.colors.accent else Cp.colors.labelSecondary)
                Text(
                    p.name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (on) Cp.colors.accent else Cp.colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val n = counts[p.slug] ?: 0
                Text(pluralStringResource(R.plurals.projects_chats, n, n), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
                Icon(if (on) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.size(16.dp), tint = Cp.colors.labelTertiary)
            }
            if (on) {
                Text(
                    stringResource(R.string.projects_chat_here),
                    Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                        .combinedClickable(role = Role.Button, onClick = { onChatHere(p.slug) })
                        .padding(start = Space.xl, end = Space.sm, top = Space.sm, bottom = Space.sm),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.accentText,
                )
                chats(p.slug)
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                .combinedClickable(role = Role.Button, onClick = onNew).padding(horizontal = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Icon(CpIcons.Plus, null, Modifier.size(18.dp), tint = Cp.colors.labelSecondary)
            Text(stringResource(R.string.projects_new), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        }
    }
}

/** Asks for a project name; blank names cannot be created. */
@Composable
internal fun ProjectNameDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val ask = SayAsk(stringResource(R.string.projects_new), stringResource(R.string.projects_name_hint), stringResource(R.string.projects_create), most = 60)
    SayDialog(ask, onDismiss) {
        onCreate(it.trim())
        null
    }
}
