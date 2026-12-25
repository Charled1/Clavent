package dev.clavent.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.tools.miniapp.MiniAppStore
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSearchField
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mini uygulamalar (ADR-0061): the small apps Clavent made, to open with one touch, and a line to have another made.
 * The page only shows and opens: making, changing, removing and rolling back are asked in a chat of their own, so the
 * approval policy still decides.
 */
@Composable
fun AppsScreen(
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val context = LocalContext.current
    val resumed = rememberResumeCount()
    val apps by produceState<List<MiniAppEntryUi>?>(null, resumed) {
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val store = MiniAppStore(File(context.filesDir, "apps"), File(context.filesDir, "home/workspace/apps"))
                    store.listing().first.map { MiniAppEntryUi(it.id, store.versions(it.id), it.manifest) }
                }.getOrDefault(emptyList())
            }
    }
    AppsContent(apps, onBack, onAsk)
}

/** The page itself; [apps] is null while the store is being read. */
@Composable
internal fun AppsContent(
    apps: List<MiniAppEntryUi>?,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
) {
    var running by remember { mutableStateOf<MiniAppEntryUi?>(null) }
    var about by remember { mutableStateOf<MiniAppEntryUi?>(null) }
    val active = running
    Box(Modifier.fillMaxSize()) {
        if (active == null) {
            MiniAppShelf(apps, onBack, onAsk, onOpen = { running = it }, onAbout = { about = it })
        } else {
            MiniAppRunner(active, onAbout = { about = active }, onClose = { running = null })
        }
        // Over the running app, which goes on where it was when this closes.
        about?.let { entry ->
            BackHandler { about = null }
            MiniAppAbout(entry, onBack = { about = null }, onAsk)
        }
    }
}

@Composable
private fun MiniAppShelf(
    apps: List<MiniAppEntryUi>?,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
    onOpen: (MiniAppEntryUi) -> Unit,
    onAbout: (MiniAppEntryUi) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxSize()) {
        CpTopBar(
            stringResource(R.string.apps_title),
            leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary) },
        )
        if (apps == null) return@Column
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
            if (apps.isEmpty()) {
                MoneyHeadline(stringResource(R.string.apps_empty))
                MoneyText(stringResource(R.string.apps_empty_what))
            } else {
                MoneyHeadline(pluralStringResource(R.plurals.apps_head, apps.size, apps.size))
                if (apps.size > SEARCH_FROM) CpSearchField(query, { query = it }, stringResource(R.string.apps_search_hint), Modifier.padding(top = Space.sm))
                val shown = filterMiniApps(apps, query, locale)
                if (shown.isEmpty()) MoneyText(stringResource(R.string.apps_no_match), Modifier.padding(top = Space.lg)) else MiniAppGrid(shown, onOpen, onAbout)
            }
            NewOne(onAsk)
        }
    }
}

/** Three beside each other, two where the letters are large. */
@Composable
private fun MiniAppGrid(
    apps: List<MiniAppEntryUi>,
    onOpen: (MiniAppEntryUi) -> Unit,
    onAbout: (MiniAppEntryUi) -> Unit,
) {
    val across = if (LocalDensity.current.fontScale > LARGE_LETTERS) 2 else 3
    Column(Modifier.fillMaxWidth().padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        apps.chunked(across).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                row.forEach { MiniAppTile(it, Modifier.weight(1f), { onOpen(it) }, { onAbout(it) }) }
                repeat(across - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** What it should do in one's own words, with examples that write themselves in. */
@Composable
private fun NewOne(onAsk: (String) -> Unit) {
    var wish by rememberSaveable { mutableStateOf("") }
    val ask = stringResource(R.string.apps_ask_new, wish.trim())
    MoneySection(stringResource(R.string.apps_new)) {
        WishField(wish, { wish = it }, stringResource(R.string.apps_new_hint), Modifier.padding(top = Space.sm)) { onAsk(ask) }
        val examples = listOf(R.string.apps_idea_1, R.string.apps_idea_2, R.string.apps_idea_3).map { stringResource(it) }
        WordSentence(
            stringResource(R.string.apps_ideas),
            examples.map { idea -> SentenceWord(idea) { wish = idea } },
            MaterialTheme.typography.bodyLarge,
            Modifier.padding(top = Space.lg),
        )
        MoneyNote(stringResource(R.string.apps_isolation_note), Modifier.padding(top = Space.md))
    }
}

private const val SEARCH_FROM = 9
private const val LARGE_LETTERS = 1.3f
