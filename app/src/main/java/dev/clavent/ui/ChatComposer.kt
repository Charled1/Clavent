package dev.clavent.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.capture.CameraShot
import dev.clavent.chat.Attachment
import dev.clavent.chat.Attachments
import dev.clavent.chat.ChatItem
import dev.clavent.chat.ProjectStore
import dev.clavent.chat.lastUserText
import dev.clavent.chat.restoredDraft
import dev.clavent.chat.retryPrompt
import dev.clavent.mcp.PauseGate
import dev.clavent.ui.chat.ComposerActions
import dev.clavent.ui.chat.ComposerField
import dev.clavent.ui.chat.DraftFiles
import dev.clavent.ui.chat.FieldActions
import dev.clavent.ui.chat.PlusMenu
import dev.clavent.ui.chat.ThreadVoice
import dev.clavent.ui.chat.TypingPreview
import dev.clavent.ui.chat.voiceDraftText
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceFlow
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Tasarım 5 · ses: the filling ring before a spoken message goes; tap = hold to edit. */
@Composable
private fun VoiceSendRing(
    progress: Float,
    onHold: () -> Unit,
    onCancel: () -> Unit,
    onSendNow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(
            Modifier
                .weight(1f)
                .clip(Radius.md)
                .clickable(role = Role.Button, onClick = onHold)
                .padding(Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            CircularProgressIndicator(
                progress = { progress },
                modifier = Modifier.size(Space.lg),
                strokeWidth = Space.xxs,
            )
            Text(stringResource(R.string.voice_ring_wait), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelSecondary)
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.voice_ring_cancel)) }
        TextButton(onClick = onSendNow) { Text(stringResource(R.string.voice_ring_send)) }
    }
}

private fun voiceErrorText(error: VoiceError): Int =
    when (error) {
        VoiceError.PERMISSION -> R.string.voice_permission
        VoiceError.UNAVAILABLE -> R.string.voice_unavailable
        VoiceError.NETWORK -> R.string.voice_network
        VoiceError.SILENCE -> R.string.voice_heard_nothing
        VoiceError.UNKNOWN -> R.string.voice_unknown
    }

/** Hero for a new chat (Dsh shows a large mark, a headline and starter suggestions). */
@Composable
fun effortLabel(value: String): String = thinkWord(value)?.let { stringResource(it.short) } ?: value

/**
 * Text field with image/file attachments, voice input and send/stop. [context] is prepended once (quick chat over another app).
 * [onSent] runs after a message is handed to Claude.
 */
@Composable
fun ChatComposer(
    app: ClaventApp,
    enabled: Boolean,
    busy: Boolean,
    initialText: String = "",
    context: String? = null,
    initialAttachments: List<Uri> = emptyList(),
    /** Text to put in the field now (edit and resend); [onInjected] tells the caller it was taken. */
    inject: String? = null,
    onInjected: () -> Unit = {},
    /** Text to append to the current draft (checklist “Use next”). */
    appendInject: String? = null,
    onAppended: () -> Unit = {},
    startWithVoice: Boolean = false,
    onAction: ((String) -> Unit)? = null,
    onSent: () -> Unit = {},
    /** Replaces the image/file buttons (main chat: ＋ menu, shield, model picker). Mic and send stay. */
    tools: (@Composable () -> Unit)? = null,
    /** Told whether the field holds text (the empty chat hides its suggestions while the user types). */
    onDraftChange: (Boolean) -> Unit = {},
    /** The draft as typed (Tasarım 5 harita lights the app it names). */
    onDraftText: (String) -> Unit = {},
    /** D.13: the message being edited; sending opens a branch from it instead of a turn in this chat. */
    branchFrom: String? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Saveable: a half-written message survives a tab switch, a rotation and the app being put away.
    var text by rememberSaveable { mutableStateOf(initialText) }
    var partial by remember { mutableStateOf<String?>(null) }

    // Said inside the composer: a toast lay over the microphone the user wants to tap again.
    var voiceNote by remember { mutableStateOf<Int?>(null) }
    var showVoiceRationale by remember { mutableStateOf(false) }
    var showVoiceSettings by remember { mutableStateOf(false) }
    var autoSendVoice by remember { mutableStateOf(false) }
    var voiceDraft by remember { mutableStateOf(false) }
    var voicePanel by remember { mutableStateOf(false) }
    // Tasarım 5 · ses: the 1.5 s ring before a spoken message goes (null = nothing waiting), and hands-free talk.
    var pendingSince by remember { mutableStateOf<Long?>(null) }
    var handsFreeOn by remember { mutableStateOf(false) }
    var listenSince by remember { mutableStateOf(0L) }
    val attached = remember { mutableStateListOf<Attachment>() }

    // Only the names are saved (inline images would overflow the Bundle): the activity recreated behind the photo or
    // file picker gets its attachments back from the uploads folder (OpenCode audit P0.3).
    var attachedNames by rememberSaveable { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(Unit) {
        if (attached.isEmpty() && attachedNames.isNotEmpty()) {
            attached.addAll(withContext(Dispatchers.IO) { app.attachments.restore(attachedNames) })
        }
        androidx.compose.runtime.snapshotFlow { attached.map { it.name } }.collect { attachedNames = it }
    }

    fun attach(uri: Uri?) {
        uri ?: return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { app.attachments.import(uri) } }
                .onSuccess { attached += it }
                .onFailure { Toast.makeText(ctx, ctx.getString(R.string.chat_attach_failed, it.message), Toast.LENGTH_LONG).show() }
        }
    }

    fun send(
        voice: Boolean,
        override: String? = null,
    ) {
        val body = (override ?: text).trim()
        if (body.isEmpty() && attached.isEmpty()) return
        // Tasarım 5 · elsiz sohbet: a spoken message starts (or keeps) the hands-free talk.
        if (voice && app.settings.handsFree.value) handsFreeOn = true
        // Tasarım 5: a project chat names its project and shared folder first, every turn.
        val projectLine =
            app.chat.currentProject()?.let(app.projects::get)?.let {
                ProjectStore.contextLine(it.name, app.projects.folder(it).path)
            } ?: ""
        val prefix = projectLine + (context?.let(::screenContextPrefix) ?: "")
        // Asked over an app (bubble/quick chat): this turn is about the user's own screen.
        if (context != null) app.agentScreen.userScreenTurn = true
        // The app map learns requests the user typed that name an app (only the user's own words, never the prefix).
        app.notifications.learnFromPrompt(body)
        // Cleared first: a fork that cannot start gives the text back at once (onFailed below).
        text = ""
        if (branchFrom != null) {
            app.chat.branch(
                branchFrom,
                prefix + body + Attachments.note(attached),
                attached.mapNotNull { it.image },
                onFailed = { text = restoredDraft(text, body) },
            )
        } else {
            app.chat.send(
                prefix + body + Attachments.note(attached),
                images = attached.mapNotNull { it.image },
                attachments = attached.map { it.name },
                speak = voice,
            )
        }
        attached.clear()
        voiceDraft = false
        onSent()
    }

    // Once per composer: a recreated sheet gets them back from the saved names instead of importing them twice.
    var importedInitial by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(initialAttachments) {
        if (!importedInitial) {
            importedInitial = true
            initialAttachments.forEach(::attach)
        }
    }
    val inputFocus = remember { FocusRequester() }
    LaunchedEffect(inject) {
        if (inject != null) {
            text = inject
            if (enabled && !voicePanel) inputFocus.requestFocus()
            voicePanel = false
            onInjected()
        }
    }
    LaunchedEffect(appendInject) {
        if (appendInject != null) {
            pendingSince = null
            voicePanel = false
            text = listOf(text.trim(), appendInject.trim()).filter(String::isNotBlank).joinToString("\n\n")
            onAppended()
        }
    }
    val drafting = text.isNotBlank()
    LaunchedEffect(drafting) { onDraftChange(drafting) }
    LaunchedEffect(text) { onDraftText(text) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { attach(it) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { attach(it) }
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
                androidx.core.content.FileProvider.getUriForFile(
                    ctx,
                    CameraShot.authority(ctx.packageName),
                    shot,
                )
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { app.attachments.import(uri) } }
                    .onSuccess { attached += it }
                    .onFailure { Toast.makeText(ctx, ctx.getString(R.string.chat_attach_failed, it.message), Toast.LENGTH_LONG).show() }
                withContext(Dispatchers.IO) { shot.delete() }
            }
        }
    val launchCamera = {
        val shot = CameraShot.newFile(ctx.cacheDir)
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, CameraShot.authority(ctx.packageName), shot)
        shotPath = shot.path
        try {
            takePicture.launch(uri)
        } catch (e: ActivityNotFoundException) {
            shotPath = null
            shot.delete()
            Toast.makeText(ctx, ctx.getString(R.string.plus_camera_missing), Toast.LENGTH_LONG).show()
        }
    }
    val activity = remember(ctx) { ctx.findActivity() }
    val voiceState by app.voice.state.collectAsState()

    fun startVoiceTurn(
        autoSend: Boolean,
        keepClock: Boolean = false,
    ) {
        partial = null
        voiceNote = null
        autoSendVoice = autoSend
        pendingSince = null
        if (!keepClock) listenSince = System.currentTimeMillis()
        app.voice.startListening(
            onPartial = { partial = it },
            onFinal = { spoken ->
                partial = null
                val heard = VoiceFlow.heard(spoken)
                if (heard.ended) handsFreeOn = false
                val body = voiceDraftText(text, heard.text)
                if (body.isNotBlank() && heard.text.isNotBlank()) {
                    text = body
                    voiceDraft = true
                    when {
                        autoSendVoice || heard.ended -> {
                            autoSendVoice = false
                            send(voice = true, override = body)
                            if (heard.ended) handsFreeOn = false
                        }
                        app.settings.sendOnSilence.value -> pendingSince = System.currentTimeMillis()
                    }
                }
            },
            onError = { error ->
                partial = null
                if (handsFreeOn && error == VoiceError.SILENCE &&
                    !VoiceFlow.silenceEnds(System.currentTimeMillis() - listenSince)
                ) {
                    startVoiceTurn(autoSend = false, keepClock = true)
                } else {
                    val wasHandsFree = handsFreeOn
                    handsFreeOn = false
                    if (!(wasHandsFree && error == VoiceError.SILENCE)) {
                        voiceNote = voiceErrorText(error)
                    }
                }
            },
        )
    }

    // The ring: after 1.5 s untouched, the spoken message goes; any edit or a tap on the ring holds it.
    var ringProgress by remember { mutableStateOf(0f) }
    LaunchedEffect(pendingSince) {
        val since = pendingSince ?: return@LaunchedEffect
        while (true) {
            val p = androidx.compose.runtime.withFrameMillis { VoiceFlow.ring(System.currentTimeMillis() - since) }
            ringProgress = p
            if (p >= 1f) break
        }
        pendingSince = null
        send(voice = true)
    }
    // Hands-free: when the spoken reply ends, the microphone opens again.
    var lastVoiceState by remember { mutableStateOf(VoiceState.IDLE) }
    LaunchedEffect(voiceState) {
        if (lastVoiceState == VoiceState.SPEAKING && voiceState == VoiceState.IDLE && handsFreeOn && enabled) {
            startVoiceTurn(
                autoSend = false,
            )
        }
        lastVoiceState = voiceState
    }

    val voicePermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                if (enabled && SpeechRecognizer.isRecognitionAvailable(ctx)) {
                    startVoiceTurn(autoSendVoice)
                } else {
                    voiceNote = R.string.voice_unavailable
                }
            } else {
                val permanentlyDenied =
                    activity != null &&
                        !ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                if (permanentlyDenied) {
                    showVoiceSettings = true
                } else {
                    voiceNote = R.string.voice_permission
                }
            }
        }

    fun beginVoiceInput(autoSend: Boolean = false) {
        if (!enabled) return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            voiceNote = R.string.voice_unavailable
            return
        }
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        when {
            granted -> startVoiceTurn(autoSend)
            activity == null -> voiceNote = R.string.voice_permission
            ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO) -> {
                autoSendVoice = autoSend
                showVoiceRationale = true
            }
            else -> {
                autoSendVoice = autoSend
                voicePermission.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val micTick = LocalHapticFeedback.current

    fun listen() {
        micTick.performHapticFeedback(HapticFeedbackType.LongPress)
        if (voiceState == VoiceState.LISTENING) {
            handsFreeOn = false
            app.voice.finishListening()
        } else {
            beginVoiceInput()
        }
    }

    if (showVoiceRationale) {
        AlertDialog(
            onDismissRequest = { showVoiceRationale = false },
            title = { Text(stringResource(R.string.chat_voice)) },
            text = { Text(stringResource(R.string.voice_rationale)) },
            confirmButton = {
                TextButton({
                    showVoiceRationale = false
                    voicePermission.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.voice_continue)) }
            },
            dismissButton = { TextButton({ showVoiceRationale = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    if (showVoiceSettings) {
        AlertDialog(
            onDismissRequest = { showVoiceSettings = false },
            title = { Text(stringResource(R.string.chat_voice)) },
            text = { Text(stringResource(R.string.voice_permission)) },
            confirmButton = {
                TextButton({
                    showVoiceSettings = false
                    activity?.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                    )
                }) { Text(stringResource(R.string.voice_settings)) }
            },
            dismissButton = { TextButton({ showVoiceSettings = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    DisposableEffect(app.voice) {
        onDispose {
            app.voice.cancelListening()
            app.voice.stopSpeaking()
        }
    }
    LaunchedEffect(startWithVoice, enabled) {
        if (!startWithVoice || !enabled) return@LaunchedEffect
        voicePanel = true
        beginVoiceInput(autoSend = true)
    }

    Column(Modifier.fillMaxWidth().padding(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (attached.isNotEmpty()) {
            DraftFiles(attached.map { it.name }) { i -> attached.getOrNull(i)?.let(attached::remove) }
        }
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
                            text = ""
                            onAction?.invoke(action)
                        }.padding(Space.sm),
                    )
                }
                passThrough.forEach { c ->
                    Text("/$c", Modifier.fillMaxWidth().clickable { text = "/$c " }.padding(Space.sm), fontFamily = FontFamily.Monospace)
                }
                if (appActions.isEmpty() && passThrough.isEmpty()) Text(stringResource(R.string.slash_none), Modifier.padding(Space.sm))
            }
        }
        TypingPreview(app, text)
        Column(Modifier.fillMaxWidth()) composer@{
            if (pendingSince != null) {
                VoiceSendRing(ringProgress, onHold = { pendingSince = null }, onCancel = {
                    pendingSince = null
                    handsFreeOn = false
                }, onSendNow = {
                    pendingSince = null
                    send(voice = true)
                })
            }
            if (handsFreeOn) {
                Text(
                    stringResource(R.string.voice_hands_free_on),
                    Modifier.fillMaxWidth().clickable(role = Role.Button) {
                        handsFreeOn = false
                        app.voice.cancelListening()
                        app.voice.stopSpeaking()
                    }.padding(horizontal = Space.md, vertical = Space.sm),
                    style = MaterialTheme.typography.labelMedium,
                    color = Cp.colors.accentText,
                )
            }
            voiceNote?.let {
                Text(
                    stringResource(it),
                    Modifier.padding(horizontal = Space.md, vertical = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.warn,
                )
            }
            if (voicePanel) {
                ThreadVoice(
                    state = voiceState,
                    levels = app.voice.level,
                    draft = voiceDraftText(text, partial),
                    onKeyboard = {
                        pendingSince = null
                        handsFreeOn = false
                        app.voice.cancelListening()
                        app.voice.stopSpeaking()
                        text = voiceDraftText(text, partial)
                        partial = null
                        voiceDraft = false
                        voicePanel = false
                    },
                    onMic = { listen() },
                    sendOrStop =
                        busy to {
                            pendingSince = null
                            if (busy) app.chat.stop() else send(voice = true)
                        },
                )
                return@composer
            }
            val paused by PauseGate.shared.paused.collectAsState()
            val picks =
                ComposerActions(
                    { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    { pickFile.launch(arrayOf("*/*")) },
                    enabled,
                    takePhoto = launchCamera,
                    attach = { attach(it) },
                    edit = { f -> text = f(text) },
                )
            ComposerField(
                text = text,
                onText = {
                    text = it
                    voiceNote = null
                    pendingSince = null
                },
                slot = SendSlot.of(busy, hasDraft = text.isNotBlank() || attached.isNotEmpty()),
                busy = busy,
                paused = paused,
                enabled = enabled,
                speakToo = text.isBlank() && attached.isNotEmpty(),
                focus = inputFocus,
                actions =
                    FieldActions(
                        onMic = {
                            voicePanel = true
                            listen()
                        },
                        onSend = { send(voice = voiceDraft) },
                        onStopAndSend = {
                            if (paused) app.stopEverything() else app.chat.stop()
                            send(voice = voiceDraft)
                        },
                        onPause = { PauseGate.shared.run { if (paused) resume() else pause() } },
                    ),
            ) {
                if (tools != null) {
                    PlusMenu(app, picks)
                } else {
                    CpIconButton(CpIcons.Image, stringResource(R.string.chat_attach_image), picks.pickImage, enabled = enabled)
                }
            }
            tools?.invoke()
        }
    }
}

/** A dashed rounded outline for a message that is still waiting. */
internal fun Modifier.dashedOutline(color: Color): Modifier =
    drawBehind {
        val r = 20.dp.toPx()
        drawRoundRect(
            color = color,
            cornerRadius = CornerRadius(r, r),
            style =
                Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())),
                ),
        )
    }

/** RETRY_LAST: re-sends the chat's last user message, when there is one. */
internal fun retryLastMessage(
    app: ClaventApp,
    items: List<ChatItem>,
) {
    val last = lastUserText(items) ?: return
    val request = retryPrompt(last)
    if (request.isNotBlank()) app.chat.send(request)
}

/** OPEN_SKILL_DRAFT: hands the draft to the MCP and skills page and opens that page. */
internal fun openSkillDraft(
    app: ClaventApp,
    name: String,
    onOpenSettings: (SettingsPage) -> Unit,
) {
    app.skillDraftOpen.offer(name)
    onOpenSettings(SettingsPage.MCP_SKILLS)
}
