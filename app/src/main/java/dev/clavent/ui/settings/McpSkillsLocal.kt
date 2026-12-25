package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.mcp.LocalMcpProbe
import dev.clavent.mcp.RemoteMcpKind
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.runtime.LocalMcpUrls
import dev.clavent.ui.FormDone
import dev.clavent.ui.FormField
import dev.clavent.ui.FormPage
import dev.clavent.ui.FormTrouble
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val LOCAL_DEFAULT_PORT = "8800"
private const val LOCAL_DEFAULT_PATH = "/mcp"

/**
 * What follows the remote servers on the page: the local (Termux) servers, their add row and the help text. The form checks the
 * connection first; a new local server cannot be saved until the probe answered, so the user sees
 * the server's reported name/version and tool list before anything is enabled.
 */
@Composable
internal fun LocalServersSection(
    app: ClaventApp,
    busy: Boolean,
    onChanged: (Boolean) -> Unit,
) {
    val mcp = app.mcpSkills
    val servers by mcp.servers.collectAsState()
    var editing by remember { mutableStateOf<RemoteMcpServer?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Pair<String, () -> Boolean>?>(null) }
    LocalServersBlock(
        servers = servers.filter { it.kind == RemoteMcpKind.LOCAL },
        busy = busy,
        onToggle = { server, on -> onChanged(mcp.setServerEnabled(server.id, on)) },
        onDelete = { server -> deleting = server.name to { mcp.deleteServer(server.id) } },
        onEdit = { server -> if (!busy) editing = server },
        onAdd = { adding = true },
    )
    if (adding || editing != null) {
        LocalServerPage(app, editing, onDone = onChanged) {
            adding = false
            editing = null
        }
    }
    deleting?.let { (name, action) ->
        ConfirmDelete(name, onConfirm = { onChanged(action()) }) { deleting = null }
    }
}

@Composable
private fun LocalServersBlock(
    servers: List<RemoteMcpServer>,
    busy: Boolean,
    onToggle: (RemoteMcpServer, Boolean) -> Unit,
    onDelete: (RemoteMcpServer) -> Unit,
    onEdit: (RemoteMcpServer) -> Unit,
    onAdd: () -> Unit,
) {
    PlainSection(stringResource(R.string.mcp_local_header), stringResource(R.string.mcp_local_help)) {
        servers.forEach { server ->
            RemoteServerRow(
                server = server,
                enabled = !busy,
                onToggle = { on -> onToggle(server, on) },
                onDelete = { onDelete(server) },
                onClick = { onEdit(server) },
            )
        }
        DiagGo(stringResource(R.string.mcp_local_add), enabled = !busy, onClick = onAdd)
    }
}

/** The form's four text fields as one value, so the fields block stays a small composable. */
private data class LocalFormValues(
    val name: String,
    val port: String,
    val path: String,
    val key: String,
)

/** Add or edit a local server: name, port, path and optional key, with the connection check first. */
@Composable
private fun LocalServerPage(
    app: ClaventApp,
    editing: RemoteMcpServer?,
    onDone: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val initialUri = editing?.let { runCatching { URI(it.url) }.getOrNull() }
    var form by remember {
        mutableStateOf(
            LocalFormValues(
                name = editing?.name.orEmpty(),
                port = initialUri?.port?.takeIf { it > 0 }?.toString() ?: LOCAL_DEFAULT_PORT,
                path = initialUri?.rawPath?.takeIf { it.isNotBlank() } ?: LOCAL_DEFAULT_PATH,
                key = "",
            ),
        )
    }
    var invalid by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<LocalMcpProbe.Outcome?>(null) }
    val scope = rememberCoroutineScope()

    fun checkConnection() {
        val url = form.port.toIntOrNull()?.let { LocalMcpUrls.localUrl(it, form.path) }
        if (url == null) {
            invalid = true
            return
        }
        val token = form.key.trim().ifBlank { editing?.let { app.mcpSkills.tokenFor(it.id) } }
        checking = true
        scope.launch {
            outcome = withContext(Dispatchers.IO) { LocalMcpProbe.check(url, token) }
            checking = false
        }
    }

    FormPage(editing?.name ?: stringResource(R.string.mcp_local_add), onClose) {
        LocalServerFields(form, editing != null, editing?.let { app.mcpSkills.hasKey(it.id) } == true) {
            form = it
            outcome = null
        }
        ProbeSection(outcome, checking, editing == null, invalid) { checkConnection() }
        FormDone(stringResource(R.string.save), enabled = localSaveEnabled(form.name, checking, editing != null, outcome)) {
            if (saveLocalForm(app, form)) {
                onDone(true)
                onClose()
            } else {
                invalid = true
            }
        }
    }
}

/** A first save waits for the probe's confirmation; an edit of a saved server does not. */
private fun localSaveEnabled(
    name: String,
    checking: Boolean,
    editing: Boolean,
    outcome: LocalMcpProbe.Outcome?,
): Boolean = name.isNotBlank() && !checking && (editing || outcome is LocalMcpProbe.Outcome.Ok)

/** Saves the form as a local server; false when the port/path is unusable or Clavent is working. */
private fun saveLocalForm(
    app: ClaventApp,
    form: LocalFormValues,
): Boolean {
    val saved = form.port.toIntOrNull()?.let { app.mcpSkills.saveLocalServer(form.name, it, form.path, form.key) }
    return saved != null
}

/** Name (locked while editing), port, path and the optional key, with its hints. */
@Composable
private fun LocalServerFields(
    form: LocalFormValues,
    nameLocked: Boolean,
    keySaved: Boolean,
    onChange: (LocalFormValues) -> Unit,
) {
    if (!nameLocked) FormField(stringResource(R.string.mcp_name), form.name, { onChange(form.copy(name = it)) })
    FormField(stringResource(R.string.mcp_local_port), form.port, { onChange(form.copy(port = it)) }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
    FormField(
        stringResource(R.string.mcp_local_path),
        form.path,
        { onChange(form.copy(path = it)) },
        keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
    )
    FormField(stringResource(R.string.mcp_key), form.key, { onChange(form.copy(key = it.trim())) }, secret = true)
    if (keySaved) MoneyNote(stringResource(R.string.mcp_key_saved), Modifier.padding(top = Space.sm))
    MoneyNote(stringResource(R.string.mcp_local_token_hint), Modifier.padding(top = Space.sm))
}

/** The check button, its answer, and the hints that gate a first save. */
@Composable
private fun ProbeSection(
    outcome: LocalMcpProbe.Outcome?,
    checking: Boolean,
    showConfirmHint: Boolean,
    invalid: Boolean,
    onCheck: () -> Unit,
) {
    DiagGo(stringResource(R.string.mcp_local_check), Modifier.padding(top = Space.sm), enabled = !checking, onClick = onCheck)
    outcome?.let { ProbeOutcomeText(it) }
    if (showConfirmHint && outcome !is LocalMcpProbe.Outcome.Ok) MoneyNote(stringResource(R.string.mcp_local_confirm_hint))
    if (invalid) FormTrouble(stringResource(R.string.mcp_local_invalid))
}

/** The probe's answer in the user's language: who answered and what it offers, or why it did not. */
@Composable
private fun ProbeOutcomeText(outcome: LocalMcpProbe.Outcome) {
    val unknown = stringResource(R.string.mcp_local_unknown)
    when (outcome) {
        is LocalMcpProbe.Outcome.Ok -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(
                        R.string.mcp_local_server_info,
                        outcome.serverName ?: unknown,
                        outcome.serverVersion ?: unknown,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(
                        R.string.mcp_local_tools,
                        outcome.tools.joinToString(", ").ifBlank { unknown },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelSecondary,
                )
            }
        }
        is LocalMcpProbe.Outcome.Failed -> {
            val text =
                when (outcome.failure) {
                    LocalMcpProbe.Failure.UNREACHABLE -> stringResource(R.string.mcp_local_unreachable)
                    LocalMcpProbe.Failure.BAD_RESPONSE -> stringResource(R.string.mcp_local_bad_response)
                    LocalMcpProbe.Failure.HTTP_ERROR ->
                        stringResource(R.string.mcp_local_http_error, outcome.httpCode ?: 0)
                    LocalMcpProbe.Failure.NOT_LOOPBACK -> stringResource(R.string.mcp_local_not_loopback)
                }
            Text(text, style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        }
    }
}
