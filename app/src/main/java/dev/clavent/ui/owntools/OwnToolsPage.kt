package dev.clavent.ui.owntools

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
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.tools.own.OwnToolStore
import dev.clavent.ui.copyText
import dev.clavent.ui.memory.MemoryClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/** Settings → Kendi aletlerim (ADR-0109): the only place where a tool the agent wrote gets its yes. */
@Composable
fun OwnToolsPage(
    app: ClaventApp,
    resumed: Int,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    val store = app.ownTools.store
    val shelves by store.shelves.collectAsState()
    var at by rememberSaveable { mutableStateOf<String?>(null) }
    var read by remember { mutableStateOf(false) }
    val bench by app.ownTools.night.bench.state.collectAsState()
    val perWeek by app.settings.ownToolsPerWeek.collectAsState()
    var jobs by remember { mutableStateOf(emptyMap<String, String>()) }

    fun change(block: OwnToolStore.() -> Unit) {
        scope.launch(Dispatchers.IO) { store.block() }
    }
    LaunchedEffect(resumed) {
        app.ownTools.open.take()?.let { at = it }
        jobs =
            withContext(Dispatchers.IO) {
                store.all()
                val attempts = app.ownTools.night.bench.now().attempts
                app.gaps.all().mapNotNull { g -> attempts.firstOrNull { it.need == g.id && it.tool.isNotEmpty() }?.let { it.tool to g.name } }.toMap()
            }
        read = true
    }
    if (!read) return
    val acts =
        OwnToolActs(
            open = { at = it },
            approve = { tool ->
                scope.launch {
                    val answer = withContext(Dispatchers.IO) { store.approve(tool.id, tool.mark) }
                    if (answer == OwnToolStore.Approval.CHANGED) Toast.makeText(ctx, R.string.own_changed, Toast.LENGTH_LONG).show()
                }
            },
            turnDown = { id ->
                at = null
                change { turnDown(id) }
            },
            turnOn = { id, on -> change { setOn(id, on) } },
            back = { id, version -> change { back(id, version) } },
            remove = { id ->
                at = null
                change { remove(id) }
            },
            copy = { copyText(ctx, it) },
            perWeek = app.settings::setOwnToolsPerWeek,
        )
    if (at != null) BackHandler { at = null }
    val one = shelves.firstOrNull { it.id == at && it.shown != null }
    when {
        one == null -> OwnToolsView(shelves, acts, NightUi.of(bench.work, perWeek, System.currentTimeMillis(), ZoneId.systemDefault()))
        one.waiting != null -> NewToolView(one, acts, jobs[one.id].takeIf { one.waiting?.tries?.isNotEmpty() == true })
        else -> OwnToolView(one, remember(resumed, locale) { MemoryClock(System.currentTimeMillis(), ZoneId.systemDefault(), locale) }, acts)
    }
}
