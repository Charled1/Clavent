package dev.clavent.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.PageSaid
import dev.clavent.ui.settings.PlainSection
import dev.clavent.ui.settings.said
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.ThinkingDots
import dev.clavent.ui.theme.WordChoices
import dev.clavent.ui.theme.searchAnchor
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val SEARCH_DEBOUNCE_MS = 250L
private const val EXPANDED_RADIUS = 100_000

/** Everything the stateless page body draws from one search: the typed query, where to look, the groups, the spinner. */
internal data class ArchiveSearchUiState(
    val query: String,
    val filter: ArchiveFilter,
    val groups: List<ArchiveGroup>,
    val searching: Boolean,
)

/**
 * Settings → "Kişisel arşiv araması" (Stitch 49): one search over chats, screen memory, agent-written documents
 * and notes. The searches are the existing ones ([ClaventApp.savedSearch], the chat listing, the
 * Download/Clavent folder); this page only runs them off the main thread and groups the hits.
 */
@Composable
internal fun ArchiveSearchPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by remember { mutableStateOf(ArchiveFilter.ALL) }
    var hits by remember { mutableStateOf<List<ArchiveHit>?>(null) }
    LaunchedEffect(query) {
        if (query.isBlank()) {
            hits = null
            return@LaunchedEffect
        }
        delay(SEARCH_DEBOUNCE_MS)
        val q = query
        hits = withContext(Dispatchers.IO) { runCatching { archiveSearch(app, q, zone) }.getOrDefault(emptyList()) }
    }
    val groups = remember(hits, filter) { groupArchiveHits(hits.orEmpty(), filter) }
    Column {
        ArchiveSearchContent(
            state =
                ArchiveSearchUiState(
                    query = query,
                    filter = filter,
                    groups = groups,
                    searching = query.isNotBlank() && hits == null,
                ),
            onQueryChange = { query = it },
            onFilter = { filter = it },
            dateLocale = LocalConfiguration.current.locales[0],
            onOpen = { hit -> openArchiveHit(app, context, hit, onNavigate) },
        )
        // A setting, so it waits under the search instead of pushing the field down.
        ArchiveFilesCard(app)
    }
}

/** Where the search looks: the place as a word in the sentence. */
internal fun archivePlaceWord(filter: ArchiveFilter): Int =
    when (filter) {
        ArchiveFilter.ALL -> R.string.archive_in_all
        ArchiveFilter.CHATS -> R.string.archive_in_chats
        ArchiveFilter.SCREENS -> R.string.archive_in_screens
        ArchiveFilter.DOCUMENTS -> R.string.archive_in_documents
        ArchiveFilter.NOTES -> R.string.archive_in_notes
    }

/** The whole page body, stateless: where it looks in one sentence, the field, then one part with its lines per group. */
@Composable
internal fun ArchiveSearchContent(
    state: ArchiveSearchUiState,
    onQueryChange: (String) -> Unit,
    onFilter: (ArchiveFilter) -> Unit,
    dateLocale: Locale,
    onOpen: (ArchiveHit) -> Unit,
) {
    var expanded by remember { mutableStateOf(emptySet<ArchiveHit>()) }
    var choosing by remember { mutableStateOf(false) }
    Column {
        PageSaid(
            listOf(said(stringResource(R.string.archive_said), stringResource(archivePlaceWord(state.filter))) { choosing = !choosing }),
            Modifier.searchAnchor(stringResource(R.string.archive_search_title)),
        )
        if (choosing) {
            val places = ArchiveFilter.entries
            WordChoices(places.map { stringResource(archivePlaceWord(it)) }, places.indexOf(state.filter), Modifier.padding(start = Space.lg)) {
                choosing = false
                onFilter(places[it])
            }
        }
        Column(Modifier.padding(vertical = Space.sm)) { CpSearchField(state.query, onQueryChange, stringResource(R.string.archive_search_hint)) }
        ArchiveStatusLine(state)
        state.groups.forEach { group ->
            ArchiveGroupBlock(
                group = group,
                query = state.query,
                dateLocale = dateLocale,
                expanded = expanded,
                onHit = { hit ->
                    // A hit with nothing to open (a chat or screen line) expands in place instead.
                    if (hit.ref != null) {
                        onOpen(hit)
                    } else {
                        expanded = if (hit in expanded) expanded - hit else expanded + hit
                    }
                },
            )
        }
    }
}

/** The line under the field: what it looks through before typing, dots while searching, "no results" after an empty search. */
@Composable
private fun ArchiveStatusLine(state: ArchiveSearchUiState) {
    when {
        state.query.isBlank() -> MoneyText(stringResource(R.string.archive_empty_hint))
        state.searching -> Column(Modifier.padding(vertical = Space.lg)) { ThinkingDots() }
        state.groups.isEmpty() -> MoneyText(stringResource(R.string.archive_no_results))
    }
}

/** One group: its name and real result count, then a line per result. */
@Composable
private fun ArchiveGroupBlock(
    group: ArchiveGroup,
    query: String,
    dateLocale: Locale,
    expanded: Set<ArchiveHit>,
    onHit: (ArchiveHit) -> Unit,
) {
    val title =
        when (group.kind) {
            ArchiveKind.CHAT -> R.string.archive_filter_chats
            ArchiveKind.SCREEN -> R.string.archive_filter_screens
            ArchiveKind.DOCUMENT -> R.string.archive_filter_documents
            ArchiveKind.NOTE -> R.string.archive_filter_notes
            ArchiveKind.PHOTO -> R.string.archive_filter_photos
            ArchiveKind.RECEIPT -> R.string.archive_filter_receipts
        }
    PlainSection(stringResource(title), pluralStringResource(R.plurals.archive_results, group.hits.size, group.hits.size)) {
        group.hits.forEachIndexed { i, hit ->
            ArchiveHitLine(hit, query, dateLocale, hit in expanded) { onHit(hit) }
            if (i < group.hits.lastIndex) HorizontalDivider(color = Cp.colors.border)
        }
    }
}

/** One result: its title, the part that matches with the words marked, and where and when it is from. */
@Composable
private fun ArchiveHitLine(
    hit: ArchiveHit,
    query: String,
    dateLocale: Locale,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val (snippet, ranges) =
        remember(hit, query, expanded) {
            highlightedSnippet(hit.snippet, query, radius = if (expanded) EXPANDED_RADIUS else SNIPPET_RADIUS)
        }
    val annotated =
        remember(snippet, ranges, c) {
            buildAnnotatedString {
                var at = 0
                ranges.forEach { r ->
                    append(snippet.substring(at, r.first))
                    withStyle(SpanStyle(color = c.accentText, fontWeight = FontWeight.SemiBold)) { append(snippet.substring(r)) }
                    at = r.last + 1
                }
                append(snippet.substring(at))
            }
        }
    val source =
        hit.detail.ifBlank {
            stringResource(
                when (hit.kind) {
                    ArchiveKind.CHAT -> R.string.archive_source_chat
                    ArchiveKind.SCREEN -> R.string.saved_kind_screen
                    ArchiveKind.DOCUMENT -> R.string.archive_source_document
                    ArchiveKind.NOTE -> R.string.archive_source_note
                    ArchiveKind.PHOTO -> R.string.archive_source_photo
                    ArchiveKind.RECEIPT -> R.string.archive_source_receipt
                },
            )
        }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = Space.md)) {
        Text(hit.title, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            annotated,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
            maxLines = if (expanded) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOfNotNull(source, hit.at?.let { formatArchiveDate(it, dateLocale) }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
    }
}
