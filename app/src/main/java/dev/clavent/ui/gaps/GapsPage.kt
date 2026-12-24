package dev.clavent.ui.gaps

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.memory.Gap
import dev.clavent.ui.copyText
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.SettingsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** The page where the user can give what a gap asks for; a sign-in or something unnamed has none. */
internal fun grantPage(grant: String): SettingsPage? =
    when (grant) {
        "app_access", "contacts", "calendar", "sms" -> SettingsPage.APP_ACCESS
        "", "login", "other" -> null
        else -> SettingsPage.PHONE_CONTROL
    }

/** The place inside the page; anything else is a gap's id. */
private const val UPDATES = "updates"

/** Settings → Eksik defteri (ADR-0108): the book, one gap and the update list, over the store the engine fills. */
@Composable
fun GapsPage(
    app: ClaventApp,
    resumed: Int,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val openPage = LocalOpenSettingsPage.current
    var read by remember { mutableStateOf<GapsUi?>(null) }
    var at by rememberSaveable { mutableStateOf<String?>(null) }

    suspend fun load() {
        read =
            withContext(Dispatchers.IO) {
                app.ownTools.night.bench.now()
                app.ownTools.store.all()
                GapsUi(app.gaps.all(), app.gaps.enabled, MemoryClock(System.currentTimeMillis(), ZoneId.systemDefault(), locale))
            }
    }

    fun change(block: () -> Unit) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching(block) }
            load()
        }
    }
    LaunchedEffect(resumed) {
        app.gapOpen.take()?.let { at = it }
        load()
    }
    val bench by app.ownTools.night.bench.state.collectAsState()
    val shelves by app.ownTools.store.shelves.collectAsState()
    val writing by app.ownTools.night.writing.collectAsState()
    val perWeek by app.settings.ownToolsPerWeek.collectAsState()
    val ui = read?.copy(night = GapNights(bench.attempts, shelves, writing, perWeek)) ?: return
    val title = stringResource(R.string.gaps_up_title)
    val acts =
        GapActs(
            open = { at = it.id },
            give = { g -> grantPage(g.grant)?.let { page -> { openPage(page) } } },
            updates = { at = UPDATES },
            writes = { on -> change { app.gaps.setEnabled(on) } },
            clear = { change { app.gaps.clear() } },
            delete = { g ->
                at = null
                change { app.gaps.forget(g.id) }
            },
            write = { g ->
                app.ownTools.night.writeNow(g.id) { answered ->
                    if (!answered) scope.launch { Toast.makeText(ctx, R.string.gap_write_failed, Toast.LENGTH_LONG).show() }
                }
            },
            tool = { id ->
                app.ownTools.open.offer(id)
                openPage(SettingsPage.OWN_TOOLS)
            },
            share = { text ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                ctx.startActivity(Intent.createChooser(send, title))
            },
            copy = { copyText(ctx, it) },
        )
    if (at != null) BackHandler { at = null }
    val one: Gap? = ui.gaps.firstOrNull { it.id == at }
    when {
        at == UPDATES -> GapUpdatesView(ui, acts)
        one != null -> GapView(one, ui.clock, acts, ui.night)
        else -> GapBookView(ui, acts)
    }
}
