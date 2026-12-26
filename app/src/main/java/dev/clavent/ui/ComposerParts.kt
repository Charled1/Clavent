package dev.clavent.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.capture.CameraShot
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch
import java.io.File

/** What "/" offers while a command is being typed: the app's own actions first, then the engine's commands. */
@Composable
internal fun SlashPalette(
    app: ClaventApp,
    text: String,
    onText: (String) -> Unit,
    onAction: ((String) -> Unit)?,
) {
    val commands by app.chat.commands.collectAsState()
    val query = text.takeIf { it.startsWith("/") && ' ' !in it && '\n' !in it }?.drop(1)
    if (query != null) {
        val appActions = if (onAction != null) APP_ACTIONS.filter { it.first.startsWith(query, ignoreCase = true) } else emptyList()
        val passThrough = commands.filter { it.contains(query, ignoreCase = true) }.take(30)
        Column(
            Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceVariant, Radius.sm).padding(Space.xs),
        ) {
            appActions.forEach { (action, label) ->
                Text(
                    "/$action — ${stringResource(label)}",
                    Modifier.fillMaxWidth().clickable {
                        onText("")
                        onAction?.invoke(action)
                    }.padding(Space.sm),
                )
            }
            passThrough.forEach { c ->
                Text("/$c", Modifier.fillMaxWidth().clickable { onText("/$c ") }.padding(Space.sm), fontFamily = FontFamily.Monospace)
            }
            if (appActions.isEmpty() && passThrough.isEmpty()) Text(stringResource(R.string.slash_none), Modifier.padding(Space.sm))
        }
    }
}

/** Why the microphone is needed, or where to allow it. */
@Composable
internal fun MicrophoneDialog(
    @StringRes text: Int,
    @StringRes yes: Int,
    onDismiss: () -> Unit,
    onYes: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.chat_voice)) },
    text = { Text(stringResource(text)) },
    confirmButton = {
        TextButton({
            onDismiss()
            onYes()
        }) { Text(stringResource(yes)) }
    },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
)

/** Opens the system camera; [onShot] gets the picture and the call that deletes the camera's own copy. */
@Composable
internal fun rememberCamera(onShot: (uri: Uri, delete: () -> Unit) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    // E1: the system camera writes into cache/camera through the private FileProvider; the copy in uploads is what stays.
    var shotPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePicture =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            val shot = shotPath?.let { File(it) }
            shotPath = null
            if (shot == null) return@rememberLauncherForActivityResult
            if (!ok || shot.length() == 0L) {
                shot.delete()
                return@rememberLauncherForActivityResult
            }
            val uri =
                FileProvider.getUriForFile(
                    ctx,
                    CameraShot.authority(ctx.packageName),
                    shot,
                )
            onShot(uri) { shot.delete() }
        }
    return {
        val shot = CameraShot.newFile(ctx.cacheDir)
        val uri = FileProvider.getUriForFile(ctx, CameraShot.authority(ctx.packageName), shot)
        shotPath = shot.path
        // A phone without a camera app, or one that refuses it.
        runCatching { takePicture.launch(uri) }.onFailure {
            shotPath = null
            shot.delete()
            Toast.makeText(ctx, ctx.getString(R.string.plus_camera_missing), Toast.LENGTH_LONG).show()
        }
    }
}
