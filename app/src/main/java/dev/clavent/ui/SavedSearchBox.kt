package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** D.15 "Search saved": one box over memory, lists, screen memory and summaries (it replaced the screen-only box). */
@Composable
internal fun SavedSearchBox(
    app: ClaventApp,
    /** E1: the composer's "+" sheet picks a hit into the draft. */
    onPick: ((dev.clavent.memory.SavedHit) -> Unit)? = null,
    /** D.15: without [onPick], a tap opens the hit (memory editor, list) or shows its full text. */
    onOpen: (dev.clavent.memory.HitAction) -> Unit = {},
) {
    var expanded by remember { mutableStateOf(emptySet<dev.clavent.memory.SavedHit>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<dev.clavent.memory.SavedHit>?>(null) }
    LaunchedEffect(query) {
        if (query.isBlank()) {
            hits = null
            return@LaunchedEffect
        }
        delay(250)
        hits = withContext(Dispatchers.IO) { runCatching { app.savedSearch(query, 20) }.getOrDefault(emptyList()) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpSearchField(query, { query = it }, stringResource(R.string.saved_search_hint))
        hits?.let { list ->
            if (list.isEmpty()) PageNote(stringResource(R.string.saved_search_none))
            list.forEach { h ->
                val kind =
                    stringResource(
                        when (h.kind) {
                            dev.clavent.memory.SavedKind.MEMORY -> R.string.saved_kind_memory
                            dev.clavent.memory.SavedKind.LIST -> R.string.saved_kind_list
                            dev.clavent.memory.SavedKind.SCREEN -> R.string.saved_kind_screen
                            dev.clavent.memory.SavedKind.SUMMARY -> R.string.saved_kind_summary
                        },
                    )
                val open = h in expanded
                Column(
                    Modifier.fillMaxWidth().clip(Radius.md).clickable(role = androidx.compose.ui.semantics.Role.Button) {
                        if (onPick != null) {
                            onPick(h)
                        } else {
                            val action = dev.clavent.memory.hitAction(h)
                            if (action == dev.clavent.memory.HitAction.Expand) expanded = if (open) expanded - h else expanded + h
                            onOpen(action)
                        }
                    }.padding(horizontal = Space.lg, vertical = Space.sm),
                ) {
                    Text(
                        listOfNotNull(kind, h.at?.toString(), h.title.takeIf { it.isNotBlank() }).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = Cp.colors.accentText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        h.snippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelSecondary,
                        maxLines = if (open) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
