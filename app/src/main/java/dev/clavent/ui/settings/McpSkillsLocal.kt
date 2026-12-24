package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.mcp.LocalMcpProbe
import dev.clavent.mcp.RemoteMcpKind
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.runtime.LocalMcpUrls
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI

private const val LOCAL_DEFAULT_PORT = "8800"
private const val LOCAL_DEFAULT_PATH = "/mcp"

/**
 * What follows the remote servers on the page: the local (Termux) servers, their add row and the help text. The dialog checks the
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
        LocalServerDialog(app, editing, onDone = onChanged) {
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

/** The dialog's four text fields as one value, so the fields block stays a small composable. */
private data class LocalFormValues(
    val name: String,
    val port: String,
    val path: String,
    val key: String,
)

/** Add or edit a local server: name, port, path and optional key, with the connection check first. */
@Composable
private fun LocalServerDialog(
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

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(editing?.name ?: stringResource(R.string.mcp_local_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LocalServerFields(form, editing != null, editing?.let { app.mcpSkills.hasKey(it.id) } == true) {
                    form = it
                    outcome = null
                }
                ProbeSection(outcome, checking, editing == null, invalid) { checkConnection() }
            }
        },
        confirmButton = {
            TextButton(
                enabled = localSaveEnabled(form.name, checking, editing != null, outcome),
                onClick = {
                    if (saveLocalForm(app, form)) {
                        onDone(true)
                        onClose()
                    } else {
                        invalid = true
                    }
                },
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) } },
    )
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
    OutlinedTextField(
        form.name,
        { onChange(form.copy(name = it)) },
        label = { Text(stringResource(R.string.mcp_name)) },
        singleLine = true,
        enabled = !nameLocked,
    )
    OutlinedTextField(
        form.port,
        { onChange(form.copy(port = it)) },
        label = { Text(stringResource(R.string.mcp_local_port)) },
        singleLine = true,
    )
    OutlinedTextField(
        form.path,
        { onChange(form.copy(path = it)) },
        label = { Text(stringResource(R.string.mcp_local_path)) },
        singleLine = true,
    )
    OutlinedTextField(
        form.key,
        { onChange(form.copy(key = it.trim())) },
        label = { Text(stringResource(R.string.mcp_key)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
    )
    if (keySaved) {
        Text(
            stringResource(R.string.mcp_key_saved),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
    }
    Text(
        stringResource(R.string.mcp_local_token_hint),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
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
    TextButton(enabled = !checking, onClick = onCheck) {
        Text(stringResource(R.string.mcp_local_check))
    }
    outcome?.let { ProbeOutcomeText(it) }
    if (showConfirmHint && outcome !is LocalMcpProbe.Outcome.Ok) {
        Text(
            stringResource(R.string.mcp_local_confirm_hint),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
    }
    if (invalid) {
        Text(
            stringResource(R.string.mcp_local_invalid),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.warn,
        )
    }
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
