package dev.clavent.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.live.LiveService
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.lockedRows
import dev.clavent.quick.quickMood
import dev.clavent.quick.rememberSmallWork
import dev.clavent.ui.PendingApprovals
import dev.clavent.ui.chat.jobClock
import dev.clavent.ui.chat.jobDuration
import dev.clavent.ui.chat.liveFrame
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.page
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceState

/** The spoken chat on the screen: [SpokenTalk] talks, [SpokenChat] is the same chat as the written one. */
@Composable
fun VoiceModeScreen(
    app: ClaventApp,
    onClose: () -> Unit,
    autoListen: Boolean = true,
) {
    val context = LocalContext.current
    val close by rememberUpdatedState(onClose)
    // The answer reaches the talk that asked; the launcher needs a place before the talk exists.
    val asked = remember { arrayOfNulls<SpokenTalk>(1) }
    val audioPermission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> asked[0]?.allowed(granted) }
    val desk = remember { PhoneTalkDesk(app, context, { audioPermission.launch(Manifest.permission.RECORD_AUDIO) }, { close() }) }
    val talk = remember { SpokenTalk(PhoneTalkVoice(app.voice), desk).also { asked[0] = it } }
    LaunchedEffect(talk) { talk.run(autoListen) }
    DisposableEffect(talk) { onDispose { talk.end() } }

    val voice by app.voice.state.collectAsState()
    val items by app.chat.items.collectAsState()
    val busy by app.chat.busy.collectAsState()
    val current by app.chat.current.collectAsState()
    val pending by app.approvals.pending.collectAsState()
    val onScreen = workScreen(app) && !desk.locked()
    val work = rememberSmallWork(items, pending.isNotEmpty())
    val clock = jobClock(busy)
    val displayId by app.agentScreen.displayId.collectAsState()

    Box(
        Modifier
            .fillMaxSize()
            .page()
            .clickable(
                // The microphone button starts a session. Once active, tap the surface to interrupt.
                enabled = talk.started && pending.isEmpty(),
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = talk::onSurface,
            ),
    ) {
        SpokenChat(
            SpokenView(
                items = if (desk.locked()) lockedRows(items) else items,
                busy = busy,
                work = work,
                mood = if (voice == VoiceState.LISTENING) BubbleMood.LISTENING else quickMood(busy, work.head),
                clock = if (busy && current.turnStartedAt > 0) jobDuration(current.turnStartedAt, clock) else null,
                voice = voice,
                caption = stringResource(caption(talk, voice, busy, onScreen, pending.isNotEmpty())),
                heard = talk.heard,
                aloud = !talk.muted,
                screen = if (talk.started && busy && onScreen) liveFrame(app, LIVE_WIDTH) else null,
                displayId = displayId,
            ),
            app.voice.level,
            SpokenActs(
                onMic = talk::onMic,
                onClose = onClose,
                onKeyboard = {
                    context.startActivity(written(context, desk.locked()))
                    onClose()
                },
                onAloud = talk::onAloud,
                onStop = {
                    app.stopTurn()
                    talk.onStopped()
                },
                onLive = {
                    // The talk goes on over other apps; this screen lets go of the microphone first.
                    talk.handOver()
                    if (!desk.mayHear()) {
                        desk.askToHear()
                    } else if (goLive(context)) {
                        onClose()
                    }
                },
            ),
        ) { PendingApprovals(app.approvals) }
    }
}

/** The agent works on a screen of its own and the user wants to see it. */
@Composable
private fun workScreen(app: ClaventApp): Boolean {
    val occupied by app.agentScreen.occupied.collectAsState()
    val show by app.settings.voiceShowScreen.collectAsState()
    val display by app.agentScreen.displayId.collectAsState()
    return occupied && show && display != null
}

@StringRes
private fun caption(
    talk: SpokenTalk,
    voice: VoiceState,
    busy: Boolean,
    onScreen: Boolean,
    asks: Boolean,
): Int =
    when {
        talk.error == VoiceError.PERMISSION -> R.string.voice_permission
        talk.error == VoiceError.NETWORK -> R.string.voice_network
        talk.error != null -> R.string.voice_unavailable
        !talk.started -> R.string.live_begin
        asks && voice == VoiceState.IDLE -> R.string.say_waiting
        talk.hushed && busy -> R.string.voice_hushed
        voice == VoiceState.LISTENING -> R.string.voice_listening
        voice == VoiceState.SPEAKING -> R.string.voice_hush
        busy && onScreen -> R.string.voice_working
        busy -> R.string.voice_thinking
        else -> R.string.voice_tap_to_talk
    }

/** The same chat, written: the app itself, or the small chat while the phone is locked. */
private fun written(
    context: Context,
    locked: Boolean,
): Intent =
    if (locked) {
        Intent(context, AssistSheetActivity::class.java).putExtra(AssistSheetActivity.EXTRA_OWNER, true)
    } else {
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name)
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/** True when the talk goes on over other apps; without the permission its settings page opens. */
private fun goLive(context: Context): Boolean {
    if (Settings.canDrawOverlays(context)) {
        LiveService.start(context)
        return true
    }
    Toast.makeText(context, R.string.live_open_overlay, Toast.LENGTH_LONG).show()
    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    return false
}

private class PhoneTalkDesk(
    private val app: ClaventApp,
    private val context: Context,
    private val ask: () -> Unit,
    private val leave: () -> Unit,
) : TalkDesk {
    override val items get() = app.chat.items
    override val busy get() = app.chat.busy
    override val pending get() = app.approvals.pending
    override val narration get() = app.settings.narration
    override val voiceApproval get() = app.settings.voiceApproval
    override val bargeIn get() = app.settings.bargeIn

    override fun mayHear() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun askToHear() = ask()

    override fun locked() = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    override fun send(text: String) {
        app.chat.send(text)
    }

    override fun stop() {
        app.chat.stop()
    }

    override fun resolve(
        id: Int,
        allow: Boolean,
    ) {
        app.approvals.resolve(id, allow = allow)
    }

    override fun words(id: Int): String = context.getString(id)

    override fun close() = leave()

    override fun now() = SystemClock.elapsedRealtime()
}

private const val LIVE_WIDTH = 540
