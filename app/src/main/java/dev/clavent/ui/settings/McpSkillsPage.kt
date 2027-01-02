package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.chat.Skill
import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.chat.SkillLibraryState
import dev.clavent.keepalive.TokenStore
import dev.clavent.mcp.RemoteMcpKind
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.ui.FormDone
import dev.clavent.ui.FormField
import dev.clavent.ui.FormPage
import dev.clavent.ui.FormTrouble
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** The host part of a server URL for its subtitle ("https://10.0.0.119:8790/mcp" → "10.0.0.119:8790"). */
fun serverHostLabel(url: String): String {
    val hostPort = url.substringAfter("://", url).substringBefore("/")
    return hostPort.ifBlank { url }
}

/**
 * Settings → Capabilities → MCP and skills: how many skills and extra servers are on, the drafts waiting for the user,
 * the skills, the remote and local servers (a switch is the enabled flag the engine connects with, never a claim that
 * the server is reachable right now) and the phone's own server with its token rotation.
 */
@Composable
fun McpSkillsPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    resumed: Int,
) {
    val context = LocalContext.current
    val mcp = app.mcpSkills
    val busy by app.chat.anyBusy.collectAsState()
    val servers by mcp.servers.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val skills = remember(resumed, version) { mcp.skills() }
    val library = remember(resumed, version) { mcp.library() }
    var editing by remember { mutableStateOf<RemoteMcpServer?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addingSkill by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Pair<String, () -> Boolean>?>(null) }
    var trouble by remember { mutableStateOf<Int?>(null) }

    fun check(ok: Boolean) {
        trouble = if (ok) null else R.string.mcp_skills_failed
        version++
    }

    var viewing by remember { mutableStateOf<SkillLibraryItem?>(null) }

    /** Turning a skill on always opens its preview first; turning it off applies at once. */
    fun toggleSkill(
        name: String,
        on: Boolean,
    ) {
        if (on) {
            viewing = library.firstOrNull { it.name == name && it.state != SkillLibraryState.DRAFT }
        } else {
            check(mcp.setSkillEnabled(name, on))
        }
    }

    val drafts = remember(resumed, version) { mcp.drafts() }
    var preview by remember(app.skillDraftOpen.request?.id) {
        mutableStateOf(draftPreviewFor(app.skillDraftOpen, drafts))
    }
    var replacing by remember { mutableStateOf<SkillDrafts.Draft?>(null) }

    fun activated(
        draft: SkillDrafts.Draft,
        overwrite: Boolean,
    ) {
        when (mcp.activateDraft(draft.name, overwrite, draft.hash)) {
            SkillDrafts.Activation.DONE -> check(true)
            SkillDrafts.Activation.EXISTS -> replacing = draft
            SkillDrafts.Activation.CHANGED -> {
                check(false)
                trouble = R.string.skill_draft_changed
            }
            else -> check(false)
        }
    }
    Column {
        McpOpening(skills.count { it.enabled }, servers.count { it.enabled && it.invalidReason == null }, busy, trouble)
        if (drafts.isNotEmpty()) DraftsBlock(drafts, library) { preview = it }
        SkillsBlock(
            app = app,
            skills = skills,
            library = library,
            busy = busy,
            canAdd = app.chat.skillInstallPath() != null,
            actions =
                SkillActions(
                    onToggle = { name, on -> toggleSkill(name, on) },
                    onAdd = { addingSkill = true },
                    onImported = { check(true) },
                    onView = { name ->
                        viewing = library.firstOrNull { it.name == name && it.state != SkillLibraryState.DRAFT }
                    },
                ),
        )
        RemoteServersBlock(
            servers = servers,
            busy = busy,
            onToggle = { server, on -> check(mcp.setServerEnabled(server.id, on)) },
            onDelete = { server -> deleting = server.name to { mcp.deleteServer(server.id) } },
            onEdit = { server -> if (!busy) editing = server },
            onAdd = { adding = true },
        )
        LocalServersSection(app, busy) { ok -> check(ok) }
        PhoneServerCard {
            TokenStore.rotate(context)
            app.chat.reload()
        }
    }
    preview?.let { d ->
        DraftPage(
            d,
            busy = busy,
            item = library.firstOrNull { it.name == d.name && it.state == SkillLibraryState.DRAFT },
            actions =
                SkillDraftActions(
                    onActivate = { activated(d, overwrite = false) },
                    onDelete = { check(mcp.deleteDraft(d.name)) },
                    onClose = { preview = null },
                ),
        )
    }
    replacing?.let { d ->
        AlertDialog(
            onDismissRequest = { replacing = null },
            text = { Text(stringResource(R.string.skill_draft_replace, d.name)) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    replacing = null
                    activated(d, overwrite = true)
                }) { Text(stringResource(R.string.skill_draft_replace_confirm)) }
            },
            dismissButton = { TextButton(onClick = { replacing = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    viewing?.let { item ->
        SkillPreviewPage(
            item = item,
            busy = busy,
            actions =
                SkillPreviewActions(
                    onEnable = {
                        check(mcp.setSkillEnabled(item.name, true))
                        viewing = null
                    },
                    onDisable = {
                        check(mcp.setSkillEnabled(item.name, false))
                        viewing = null
                    },
                    onDelete =
                        if (item.bundled && skills.none { it.name == item.name && !it.managed }) {
                            null
                        } else {
                            {
                                deleting = item.name to { mcp.deleteSkill(item.name) }
                                viewing = null
                            }
                        },
                    onDismiss = { viewing = null },
                ),
        )
    }
    if (adding || editing != null) {
        ServerPage(app, editing, onDone = { ok -> if (ok != null) check(ok) }) {
            adding = false
            editing = null
        }
    }
    if (addingSkill) SkillAddPage(app, onNavigate) { addingSkill = false }
    deleting?.let { (name, action) ->
        ConfirmDelete(name, onConfirm = { check(action()) }) { deleting = null }
    }
}

/** What is on now, and why something here cannot be changed or was not. */
@Composable
internal fun McpOpening(
    skills: Int,
    servers: Int,
    busy: Boolean,
    trouble: Int?,
) {
    val on =
        listOfNotNull(
            if (skills > 0) pluralStringResource(R.plurals.mcp_said_skills, skills, skills) else null,
            if (servers > 0) pluralStringResource(R.plurals.mcp_said_servers, servers, servers) else null,
        )
    MoneyHeadline(
        when (on.size) {
            0 -> stringResource(R.string.mcp_said_none)
            1 -> stringResource(R.string.mcp_said_one, on[0])
            else -> stringResource(R.string.mcp_said_both, on[0], on[1])
        },
    )
    if (busy) MoneyText(stringResource(R.string.mcp_skills_busy))
    trouble?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn) }
}

@Composable
private fun RemoteServersBlock(
    servers: List<RemoteMcpServer>,
    busy: Boolean,
    onToggle: (RemoteMcpServer, Boolean) -> Unit,
    onDelete: (RemoteMcpServer) -> Unit,
    onEdit: (RemoteMcpServer) -> Unit,
    onAdd: () -> Unit,
) {
    PlainSection(stringResource(R.string.mcp_remote_header), stringResource(R.string.mcp_remote_untrusted)) {
        servers.filter { it.kind != RemoteMcpKind.LOCAL }.forEach { server ->
            RemoteServerRow(
                server = server,
                enabled = !busy,
                onToggle = { on -> onToggle(server, on) },
                onDelete = { onDelete(server) },
                onClick = { onEdit(server) },
            )
        }
        DiagGo(stringResource(R.string.mcp_server_add), enabled = !busy, onClick = onAdd)
    }
}

@Composable
private fun SkillsBlock(
    app: ClaventApp,
    skills: List<Skill>,
    library: List<SkillLibraryItem>,
    busy: Boolean,
    canAdd: Boolean,
    actions: SkillActions,
) {
    PlainSection(stringResource(R.string.mcp_skills_skills), stringResource(R.string.skills_empty).takeIf { skills.isEmpty() }) {
        skills.forEach { skill ->
            SkillRow(
                skill = skill,
                meta = library.firstOrNull { it.name == skill.name && it.state != SkillLibraryState.DRAFT },
                enabled = !busy,
                onToggle = { on -> actions.onToggle(skill.name, on) },
                onView = { actions.onView(skill.name) },
            )
        }
        PlainActs {
            DiagGo(stringResource(R.string.skill_add), enabled = !busy && canAdd, onClick = actions.onAdd)
            SkillImportHost(app, busy, actions.onImported)
        }
    }
}

@Composable
private fun DraftsBlock(
    drafts: List<SkillDrafts.Draft>,
    library: List<SkillLibraryItem>,
    onPreview: (SkillDrafts.Draft) -> Unit,
) {
    PlainSection(stringResource(R.string.skill_drafts), stringResource(R.string.skill_drafts_note)) {
        drafts.forEach { draft ->
            DraftRow(
                draft,
                library.firstOrNull { it.name == draft.name && it.state == SkillLibraryState.DRAFT },
                last = draft == drafts.last(),
            ) { onPreview(draft) }
        }
    }
}

/** Add or edit a server. The key field is always empty; a saved key is only mentioned, never shown. */
@Composable
private fun ServerPage(
    app: ClaventApp,
    editing: RemoteMcpServer?,
    onDone: (Boolean?) -> Unit,
    onClose: () -> Unit,
) {
    var name by remember { mutableStateOf(editing?.name.orEmpty()) }
    var url by remember { mutableStateOf(editing?.url ?: "https://") }
    var key by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    FormPage(editing?.name ?: stringResource(R.string.mcp_server_add), onClose) {
        if (editing == null) FormField(stringResource(R.string.mcp_name), name, { name = it })
        FormField(stringResource(R.string.mcp_url), url, { url = it.trim() }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
        FormField(stringResource(R.string.mcp_key), key, { key = it.trim() }, secret = true)
        if (editing?.auth != null) MoneyNote(stringResource(R.string.github_server_note), Modifier.padding(top = Space.sm))
        if (editing != null && app.mcpSkills.hasKey(editing.id)) MoneyNote(stringResource(R.string.mcp_key_saved), Modifier.padding(top = Space.sm))
        if (invalid) FormTrouble(stringResource(R.string.mcp_invalid))
        FormDone(stringResource(R.string.save), enabled = name.isNotBlank() && url.startsWith("http")) {
            if (app.mcpSkills.saveServer(name, url, key) == null) {
                invalid = true
            } else {
                onDone(true)
                onClose()
            }
        }
    }
}

/** What can be done with a draft, bundled so the page stays under the parameter limit. */
internal data class SkillDraftActions(
    val onActivate: () -> Unit,
    val onDelete: () -> Unit,
    val onClose: () -> Unit,
)

/** E9: what the draft says, its fingerprint, and the full body before the user activates it. */
@Composable
internal fun DraftPage(
    draft: SkillDrafts.Draft,
    busy: Boolean,
    item: SkillLibraryItem? = null,
    actions: SkillDraftActions,
) = FormPage(draft.name, actions.onClose) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val export =
        androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/markdown"),
        ) { uri ->
            if (uri != null) {
                runCatching {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use {
                        it.write(dev.clavent.chat.SkillImport.export(draft))
                    }
                }.onFailure { android.widget.Toast.makeText(context, R.string.skill_export_failed, android.widget.Toast.LENGTH_SHORT).show() }
            }
        }
    DiagGo(stringResource(R.string.skill_export_file), enabled = !busy) { export.launch("SKILL.md") }
    if (item != null) {
        SkillAbout(item, busy)
    } else {
        MoneyText(draft.description)
        MoneyNote(stringResource(R.string.skill_draft_hash, draft.hash))
        SkillCode(draft.body)
        if (busy) MoneyNote(stringResource(R.string.mcp_skills_busy), Modifier.padding(top = Space.sm))
    }
    FormDone(stringResource(R.string.skill_draft_activate), enabled = !busy && item?.canEnable != false) {
        actions.onActivate()
        actions.onClose()
    }
    DiagGo(stringResource(R.string.remove), enabled = !busy, color = Cp.colors.error) {
        actions.onDelete()
        actions.onClose()
    }
}
