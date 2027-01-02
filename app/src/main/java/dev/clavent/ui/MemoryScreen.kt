package dev.clavent.ui

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.memory.HitAction
import dev.clavent.memory.Lesson
import dev.clavent.memory.MemoryExport
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemory
import dev.clavent.memory.ridesAlong
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.RouteState
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.memory.LearnWays
import dev.clavent.ui.memory.MemoryActs
import dev.clavent.ui.memory.MemoryClock
import dev.clavent.ui.memory.MemoryEditor
import dev.clavent.ui.memory.MemoryPageView
import dev.clavent.ui.memory.MemoryUi
import dev.clavent.ui.memory.NoteActs
import dev.clavent.ui.memory.SeenActs
import dev.clavent.ui.memory.SeenWays
import dev.clavent.ui.memory.kindOf
import dev.clavent.ui.memory.rejectionLabel
import dev.clavent.ui.settings.LocalOpenSettingsPage
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

private const val HOUR_MS = 3_600_000L

/** Something that is asked once more before it is done. */
private class Asked(
    val title: Int,
    val body: Int,
    val danger: Boolean = true,
    val button: Int = title,
    val run: () -> Unit,
)

/** The stores behind the page, read together off the main thread. */
private data class MemoryReads(
    val memories: List<UserMemory> = emptyList(),
    val routes: List<NavPath> = emptyList(),
    val lessons: List<Lesson> = emptyList(),
    val lessonsOn: Boolean = true,
    val gaps: Int = 0,
    val tools: Int = 0,
    val at: Long = 0,
)

private suspend fun readMemory(app: ClaventApp): MemoryReads =
    withContext(Dispatchers.IO) {
        MemoryReads(
            runCatching { app.userMemory.all() }.getOrDefault(emptyList()),
            runCatching { app.navPaths.list() }.getOrDefault(emptyList()),
            runCatching { app.lessons.all() }.getOrDefault(emptyList()),
            app.lessons.enabled,
            runCatching { app.gaps.all().count { it.worksSince == null } }.getOrDefault(0),
            app.ownTools.store.all().count { it.live != null && it.on },
            System.currentTimeMillis(),
        )
    }

/**
 * Hafıza: what the user said and the agent learned (the encrypted store), the routes and lessons it keeps, and the
 * screen memory (ADR-0013, ADR-0035). One page; the former "learning memory" settings page is part of it.
 */
@Composable
fun MemoryScreen(
    app: ClaventApp,
    /** D.15: a list search hit opens the lists screen (the list itself goes through app.listOpen). */
    onOpenLists: () -> Unit = {},
    onSourceChat: (String) -> Unit = {},
    onOpenGaps: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val openPage = LocalOpenSettingsPage.current
    val scope = rememberCoroutineScope()
    val locale = LocalConfiguration.current.locales[0]
    var reads by remember { mutableStateOf<MemoryReads?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var fixing by remember { mutableStateOf<UserMemory?>(null) }
    var asked by remember { mutableStateOf<Asked?>(null) }
    var origin by remember { mutableStateOf<String?>(null) }
    var summary by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var digesting by remember { mutableStateOf(false) }

    fun change(block: suspend () -> Unit = {}) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { block() } }
            reads = readMemory(app)
        }
    }

    fun say(text: String) = Toast.makeText(ctx, text, Toast.LENGTH_SHORT).show()
    LaunchedEffect(app) {
        open = app.memoryItemOpen.take()
        reads = readMemory(app)
    }
    val exporter = rememberMemoryExport(app, ctx, scope)
    val now = reads ?: return
    val note =
        NoteActs(
            source = { source ->
                val id = source.substringAfter(':')
                if (source.startsWith("task:")) {
                    val task = app.tasks.tasks.value.singleOrNull { it.id == id }
                    if (task == null) {
                        say(ctx.getString(R.string.memory_missing_origin))
                    } else {
                        origin = task.name + "\n\n" + task.prompt
                    }
                } else {
                    scope.launch {
                        val exists =
                            withContext(Dispatchers.IO) {
                                app.chat.history.listing().let { (current, archived) -> current.any { it.id == id } || archived.any { it.id == id } }
                            }
                        if (exists) onSourceChat(id) else say(ctx.getString(R.string.memory_missing_origin))
                    }
                }
            },
            fix = { fixing = it },
            back = { m -> change { app.userMemory.revert(m.id) } },
            forget = { m -> asked = Asked(R.string.learning_forget, R.string.learning_forget_desc) { change { app.userMemory.delete(m.id) } } },
        )
    val acts =
        MemoryActs(
            note = note,
            forgetThese = { gone -> asked = Asked(R.string.about_forget_these, R.string.about_forget_these_desc) { change { app.userMemory.deleteAll(gone.map { it.id }) } } },
            route = { r -> change { app.navPaths.setState(r.id, if (r.state == RouteState.SUSPENDED) RouteState.ACTIVE else RouteState.SUSPENDED) } },
            forgetRoute = { r -> asked = Asked(R.string.learning_forget, R.string.learning_route_forget_desc) { change { app.navPaths.delete(r.id) } } },
            lessonsOn = { on -> change { app.lessons.setEnabled(on) } },
            forgetLesson = { l -> asked = Asked(R.string.learning_forget, R.string.lesson_forget_desc) { change { app.lessons.forget(l.id) } } },
            forgetLessons = { asked = Asked(R.string.lessons_forget_all, R.string.lessons_forget_all_desc) { change { app.lessons.clear() } } },
            learn = { w ->
                app.settings.setAutoLearn(w.learns)
                app.settings.setAutoLearnSilently(w.silently)
                app.settings.setUseSavedMemory(w.uses)
            },
            seen =
                seenActs(app, { asked = it }, { picking = true }, { summary = it }, ::say, scope) { on -> digesting = on },
            gaps = onOpenGaps,
            tools = { openPage(SettingsPage.OWN_TOOLS) },
            export = { exporter.launch("memories.json") },
            forgetAll = {
                asked =
                    Asked(R.string.about_forget_all, R.string.memory_delete_all_explicit_desc) {
                        scope.launch {
                            val n = withContext(Dispatchers.IO) { app.userMemory.deleteAll() + app.lessons.clear().also { app.gaps.clear() } }
                            reads = readMemory(app)
                            say(ctx.resources.getQuantityString(R.plurals.memories_deleted, n, n))
                        }
                    }
            },
            tell = { text ->
                when (val r = app.userMemory.save(kindOf(text, locale), text)) {
                    is MemorySaveResult.Rejected -> rejectionLabel(r.reason)
                    is MemorySaveResult.Saved -> null.also { change { } }
                }
            },
        )
    MemoryPageView(
        MemoryUi(
            now.memories, now.routes, now.lessons, now.lessonsOn, learnWays(app), seenWays(app, digesting),
            MemoryClock(now.at, remember { ZoneId.systemDefault() }, locale), app.navPaths::appName, now.gaps, now.tools,
        ),
        acts,
        open,
        { open = it },
    ) {
        SavedSearchBox(app, onOpen = { hit ->
            when (hit) {
                is HitAction.OpenMemory -> open = hit.id
                is HitAction.OpenList -> {
                    app.listOpen.offer(hit.id)
                    onOpenLists()
                }
                HitAction.Expand -> Unit
            }
        })
    }
    fixing?.let { m ->
        MemoryEditor(m, onDismiss = { fixing = null }) { kind, text, always ->
            val result = app.userMemory.save(kind, text, m.id, if (text.trim() == m.text && kind == m.kind) m.provenance else MemoryProvenance.USER, m.updatedAt)
            if (result is MemorySaveResult.Saved) {
                fixing = null
                change { if (always != ridesAlong(result.memory)) app.userMemory.setAlways(m.id, always) }
            }
            result
        }
    }
    asked?.let { AskAgain(it) { asked = null } }
    if (picking) ExcludeAppsDialog(app) { picking = false }
    origin?.let { MemorySummaryDialog(it, R.string.memory_show_origin) { origin = null } }
    summary?.let { MemorySummaryDialog(it) { summary = null } }
}

@Composable
private fun learnWays(app: ClaventApp): LearnWays {
    val learns by app.settings.autoLearn.collectAsState()
    val silently by app.settings.autoLearnSilently.collectAsState()
    val uses by app.settings.useSavedMemory.collectAsState()
    return LearnWays(learns, silently, uses)
}

@Composable
private fun seenWays(
    app: ClaventApp,
    digesting: Boolean,
): SeenWays {
    val s = app.settings
    val on by s.memoryEnabled.collectAsState()
    val until by s.memoryPausedUntil.collectAsState()
    val keep by s.memoryKeepDays.collectAsState()
    val excluded by s.memoryExcluded.collectAsState()
    val digest by s.memoryDigest.collectAsState()
    return SeenWays(on, rememberMemoryPause(until), keep, excluded.size, digest, digesting)
}

@Suppress("LongParameterList") // The screen's own small states, each set from one of the words.
private fun seenActs(
    app: ClaventApp,
    ask: (Asked) -> Unit,
    pickApps: () -> Unit,
    show: (String) -> Unit,
    say: (String) -> Unit,
    scope: CoroutineScope,
    digesting: (Boolean) -> Unit,
): SeenActs {
    val s = app.settings
    return SeenActs(
        on = { on ->
            if (on) {
                ask(Asked(R.string.mem_title, R.string.mem_confirm, danger = false, button = R.string.mem_turn_on) { s.setMemoryEnabled(true) })
            } else {
                s.setMemoryEnabled(false)
            }
        },
        pauseHour = { s.setMemoryPausedUntil(System.currentTimeMillis() + HOUR_MS) },
        pause = { s.setMemoryPausedUntil(Long.MAX_VALUE) },
        resume = { s.setMemoryPausedUntil(0) },
        keep = s::setMemoryKeepDays,
        apps = pickApps,
        digest = { on ->
            if (on) {
                ask(Asked(R.string.mem_digest, R.string.mem_digest_desc, danger = false, button = R.string.mem_turn_on) { s.setMemoryDigest(true) })
            } else {
                s.setMemoryDigest(false)
            }
        },
        digestNow = {
            scope.launch {
                digesting(true)
                val ok = runCatching { app.digest.summarize(LocalDate.now()) }.getOrDefault(false)
                digesting(false)
                say(app.getString(if (ok) R.string.mem_digest_done else R.string.mem_digest_failed))
            }
        },
        last = {
            scope.launch {
                val last = withContext(Dispatchers.IO) { runCatching { app.digest.digests.latest() }.getOrNull() }
                show(last?.let { "${it.date}\n\n${it.note.trim()}" }.orEmpty())
            }
        },
        deleteToday = {
            ask(
                Asked(R.string.seen_delete_today, R.string.mem_delete_today_desc) {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            app.memory.store.deleteDay(LocalDate.now())
                            runCatching { app.vault.deleteLegacyDay(LocalDate.now()) }
                        }
                        say(app.getString(R.string.mem_deleted))
                    }
                },
            )
        },
        deleteAll = {
            ask(
                Asked(R.string.seen_delete_all, R.string.mem_delete_all_desc) {
                    scope.launch {
                        val n = withContext(Dispatchers.IO) { app.memory.store.deleteAll().also { runCatching { app.vault.wipeLegacy() } } }
                        say(app.getString(R.string.mem_deleted_n, n))
                    }
                },
            )
        },
    )
}

@Composable
private fun rememberMemoryPause(pausedUntil: Long): Boolean {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(pausedUntil) {
        now = System.currentTimeMillis()
        if (pausedUntil != Long.MAX_VALUE && pausedUntil > now) {
            delay(pausedUntil - now + 50)
            now = System.currentTimeMillis()
        }
    }
    return now < pausedUntil
}

/** SAF export of every explicit memory as JSON (application/json); no network, contents never logged. */
@Composable
private fun rememberMemoryExport(
    app: ClaventApp,
    ctx: Context,
    scope: CoroutineScope,
): ManagedActivityResultLauncher<String, Uri?> =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val exported =
                withContext(Dispatchers.IO) {
                    runCatching {
                        val memories = app.userMemory.all()
                        ctx.contentResolver.openOutputStream(uri)?.use { it.write(MemoryExport.serialize(memories).toByteArray(Charsets.UTF_8)) }
                            ?.let { memories.size }
                    }.getOrNull()
                }
            val msg = if (exported != null) ctx.resources.getQuantityString(R.plurals.memories_exported, exported, exported) else ctx.getString(R.string.export_failed)
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

@Composable
private fun AskAgain(
    asked: Asked,
    close: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(asked.title)) },
        text = { Text(stringResource(asked.body)) },
        confirmButton = {
            CpButton(stringResource(asked.button), {
                close()
                asked.run()
            }, danger = asked.danger)
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

@Composable
private fun MemorySummaryDialog(
    text: String,
    title: Int = R.string.mem_show_summary,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Text(
                text.ifEmpty { stringResource(R.string.mem_no_summary) },
                Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall,
            )
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) } },
    )
}

@Composable
private fun ExcludeAppsDialog(
    app: ClaventApp,
    onDismiss: () -> Unit,
) {
    val excluded by app.settings.memoryExcluded.collectAsState()
    var apps by remember { mutableStateOf<List<InstalledApps.App>>(emptyList()) }
    LaunchedEffect(Unit) {
        apps =
            withContext(Dispatchers.IO) {
                InstalledApps(app).launchable().sortedBy { it.label.lowercase() }
            }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mem_exclude)) },
        text = {
            LazyColumn {
                items(apps.size, key = { apps[it].packageName }) { i ->
                    val a = apps[i]
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { app.settings.setMemoryExcluded(a.packageName, a.packageName !in excluded) }
                            .padding(vertical = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(a.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Checkbox(
                            checked = a.packageName in excluded,
                            onCheckedChange = { app.settings.setMemoryExcluded(a.packageName, it) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) } },
    )
}
