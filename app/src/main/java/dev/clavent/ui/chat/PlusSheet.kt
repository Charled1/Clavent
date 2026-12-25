package dev.clavent.ui.chat

import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.TaskTemplate
import dev.clavent.chat.ProjectStore
import dev.clavent.chat.Skill
import dev.clavent.checklist.Checklist
import dev.clavent.ui.SavedSearchBox
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PlusPage { MAIN, LISTS, SAVED, SKILLS, TEMPLATES, PROJECTS }

/**
 * E1: the composer's "+" sheet (spec 2026-11-28-composer-plus-sheet-design). Everything lands in the draft or the
 * attachments and waits for the user's send; a template is the one exception and starts only after its confirm card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlusSheet(
    app: ClaventApp,
    actions: ComposerActions,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf(PlusPage.MAIN) }
    var confirm by remember { mutableStateOf<TaskTemplate?>(null) }
    val usage = remember { PlusUsage(ctx) }
    var naming by remember { mutableStateOf(false) }

    fun toast(res: Int) = Toast.makeText(ctx, ctx.getString(res), Toast.LENGTH_SHORT).show()

    fun done(after: () -> Unit) {
        onDismiss()
        after()
    }

    fun paste() {
        val item = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
        when (PlusInsert.clip(item?.uri != null, item?.text)) {
            ClipKind.ATTACH -> done { actions.attach(item!!.uri) }
            ClipKind.TEXT -> done { actions.edit { PlusInsert.append(it, item!!.text.toString()) } }
            ClipKind.EMPTY -> toast(R.string.plus_clip_empty)
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.lg).padding(bottom = Space.lg).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            if (page == PlusPage.MAIN) {
                // Tasarım 5: one 4-wide grid, the most used first (PlusOrder); each tap counts.
                val tiles =
                    mapOf<String, Triple<ImageVector, Int, () -> Unit>>(
                        "camera" to Triple(CpIcons.Camera, R.string.plus_camera) { done(actions.takePhoto) },
                        "photos" to Triple(CpIcons.Image, R.string.plus_photos) { done(actions.pickImage) },
                        "files" to Triple(CpIcons.Attach, R.string.plus_files) { done(actions.pickFile) },
                        "clipboard" to Triple(CpIcons.Copy, R.string.plus_clipboard, ::paste),
                        "lists" to Triple(CpIcons.Check, R.string.plus_lists) { page = PlusPage.LISTS },
                        "saved" to Triple(CpIcons.Search, R.string.plus_saved) { page = PlusPage.SAVED },
                        "skills" to Triple(CpIcons.Notebook, R.string.plus_skills) { page = PlusPage.SKILLS },
                        "templates" to Triple(CpIcons.Play, R.string.plus_templates) { page = PlusPage.TEMPLATES },
                    )
                val order = remember { PlusOrder.order(PlusOrder.BASE, usage.counts()) }
                order.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        row.forEach { key ->
                            val (icon, label, run) = tiles.getValue(key)
                            Tile(icon, stringResource(label), Modifier.weight(1f)) {
                                usage.bump(key)
                                run()
                            }
                        }
                    }
                }
                Spacer(Modifier.size(Space.xs))
                // E13: plan mode (the engine's /plan); on while armed or while the engine reports it.
                val planning by app.chat.planMode.collectAsState()
                val armed by app.chat.planArmed.collectAsState()
                val planOn = planning || armed
                Line(CpIcons.Edit, stringResource(if (planOn) R.string.plus_plan_off else R.string.plus_plan_on)) { done { app.chat.setPlan(!planOn) } }
                // Tasarım 5: put this chat in a project (shared folder for all its chats).
                val inProject = remember { app.chat.currentProject()?.let(app.projects::get) }
                Line(
                    CpIcons.Notebook,
                    inProject?.let { stringResource(R.string.plus_project_in, it.name) } ?: stringResource(R.string.plus_project),
                ) { page = PlusPage.PROJECTS }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CpIconButton(CpIcons.ArrowBack, stringResource(R.string.plus_back), { page = PlusPage.MAIN })
                    Text(
                        stringResource(
                            when (page) {
                                PlusPage.LISTS -> R.string.plus_lists
                                PlusPage.SAVED -> R.string.plus_saved
                                PlusPage.SKILLS -> R.string.plus_skills
                                PlusPage.PROJECTS -> R.string.plus_project
                                else -> R.string.plus_templates
                            },
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    when (page) {
                        PlusPage.LISTS -> {
                            val lists by produceState<List<Checklist>?>(null) {
                                value = withContext(Dispatchers.IO) { runCatching { app.checklists.all() }.getOrDefault(emptyList()) }
                            }
                            Picks(lists, { it.title }) { l ->
                                val block = PlusInsert.listBlock(l.title, l.content)
                                if (block == null) toast(R.string.plus_list_empty) else done { actions.edit { PlusInsert.append(it, block) } }
                            }
                        }
                        PlusPage.SAVED ->
                            SavedSearchBox(app, onPick = { h ->
                                done { actions.edit { PlusInsert.append(it, PlusInsert.quote(h.title, h.snippet)) } }
                            })
                        PlusPage.SKILLS -> {
                            val skills by produceState<List<Skill>?>(null) {
                                value = withContext(Dispatchers.IO) { runCatching { app.mcpSkills.skills().filter { it.enabled } }.getOrDefault(emptyList()) }
                            }
                            Picks(skills, { it.name }) { s ->
                                val prefix = ctx.getString(R.string.plus_skill_prefix, s.name) + " "
                                done { actions.edit { PlusInsert.withSkill(it, prefix) } }
                            }
                        }
                        PlusPage.PROJECTS -> {
                            val projects by produceState<List<ProjectStore.Project>?>(null) {
                                value = withContext(Dispatchers.IO) { app.projects.list() }
                            }
                            val current = app.chat.currentProject()
                            Picks(projects, { if (it.slug == current) "✓ " + it.name else it.name }) { p ->
                                done {
                                    app.chat.setProject(p.slug)
                                    Toast.makeText(ctx, ctx.getString(R.string.plus_project_joined, p.name), Toast.LENGTH_SHORT).show()
                                }
                            }
                            Line(CpIcons.Plus, stringResource(R.string.projects_new)) { naming = true }
                            if (current != null) Line(CpIcons.Close, stringResource(R.string.plus_project_leave)) { done { app.chat.setProject(null) } }
                        }
                        else -> {
                            val templates by produceState<List<TaskTemplate>?>(null) {
                                value = withContext(Dispatchers.IO) { runCatching { app.tasks.templates.all() }.getOrDefault(emptyList()) }
                            }
                            Picks(templates?.sortedBy { it.name.lowercase() }, { it.name }) { confirm = it }
                        }
                    }
                }
            }
        }
    }

    if (naming) {
        ProjectNameDialog(onDismiss = { naming = false }) { name ->
            naming = false
            app.scope.launch {
                val p = withContext(Dispatchers.IO) { app.projects.create(name) }
                app.chat.setProject(p.slug)
                onDismiss()
                Toast.makeText(ctx, ctx.getString(R.string.plus_project_joined, p.name), Toast.LENGTH_SHORT).show()
            }
        }
    }

    confirm?.let { t ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.plus_template_run_title)) },
            text = { Text(stringResource(R.string.plus_template_run_desc, t.name, t.steps.size)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    onDismiss()
                    // G1/D5: app scope, not the sheet's — dismissing cancelled ours before the enqueue ran.
                    app.scope.launch {
                        val queued = withContext(Dispatchers.IO) { runCatching { app.tasks.enqueueTemplate(t, app.chat.currentSession()) }.getOrNull() }
                        toast(if (queued != null) R.string.plus_template_started else R.string.plus_template_failed)
                    }
                }) { Text(stringResource(R.string.plus_template_run)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

@Composable
private fun Tile(
    icon: ImageVector,
    label: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.clip(Radius.md).clickable(role = Role.Button, onClick = onClick).padding(vertical = Space.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Box(Modifier.size(48.dp).clip(Radius.md), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(24.dp), tint = Cp.colors.accentText)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Line(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = Cp.colors.labelSecondary)
        Spacer(Modifier.width(Space.md))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(CpIcons.ChevronRight, null, Modifier.size(18.dp), tint = Cp.colors.labelTertiary)
    }
}

/** A picker list; null while loading, a "nothing yet" line when empty. */
@Composable
private fun <T> Picks(
    items: List<T>?,
    label: (T) -> String,
    onPick: (T) -> Unit,
) {
    items ?: return
    if (items.isEmpty()) {
        Text(stringResource(R.string.plus_none), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        return
    }
    items.forEach { item ->
        Text(
            label(item),
            Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md).clickable(role = Role.Button) { onPick(item) }
                .padding(horizontal = Space.sm, vertical = Space.sm),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
