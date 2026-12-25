package dev.clavent.ui.settings

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.AssistRole
import dev.clavent.assistant.Narration
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.engine.Capability
import dev.clavent.settings.AppLanguage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor
import dev.clavent.voice.PiperCatalog
import dev.clavent.voice.PiperState
import dev.clavent.voice.ReadVoice
import dev.clavent.voice.WakeWordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val OLD_CHAT_DAYS = 30
private const val MB = 1_000_000

/** Nasıl konuşurum (maketler-13): style, language, voice and name in one sentence; everything about the voice behind three rows. */
@Composable
fun ConversationPage(app: ClaventApp) {
    val context = LocalContext.current
    val nav = LocalSettingsNav.current
    when (nav.part) {
        SettingsPart.TALK_VOICE ->
            Column {
                VoiceSection(app)
                VoiceModeSection(app)
            }
        SettingsPart.TALK_LIVE -> {
            val minutes by app.settings.liveMinutes.collectAsState()
            val behind by app.settings.liveBehind.collectAsState()
            val touch by app.settings.liveTouchTakes.collectAsState()
            val quick by app.settings.liveQuick.collectAsState()
            LiveUseView(
                minutes,
                quick,
                behind,
                touch,
                app.settings::setLiveMinutes,
                app.settings::setLiveQuick,
                app.settings::setLiveBehind,
                app.settings::setLiveTouchTakes,
            )
        }
        SettingsPart.TALK_ROLE -> AssistantRolePart()
        SettingsPart.TALK_OLD -> OldChatsPart(app)
        else -> {
            val personality by app.settings.personality.collectAsState()
            val aloud by app.settings.speakReplies.collectAsState()
            val name by app.settings.userName.collectAsState()
            val archive by app.settings.autoArchive.collectAsState()
            var lang by remember { mutableStateOf(AppLanguage.current(context)) }
            val languages = listOf("" to R.string.lang_system, "tr" to R.string.lang_tr, "en" to R.string.lang_en)
            TalkView(
                style =
                    TalkWord(
                        AppSettings.PERSONALITIES.map { stringResource(it.second) },
                        AppSettings.PERSONALITIES.indexOfFirst { it.first == personality }.coerceAtLeast(0),
                    ) { app.settings.setPersonality(AppSettings.PERSONALITIES[it].first) },
                language =
                    TalkWord(
                        languages.map { stringResource(it.second) },
                        languages.indexOfFirst { it.first == lang }.coerceAtLeast(0),
                    ) {
                        lang = languages[it].first
                        AppLanguage.set(context, lang)
                    }.takeIf { AppLanguage.supported() },
                voice = TalkVoice(aloud, name, archive, assistantRoleState(rememberAssistRole())),
                acts = TalkActs({ app.settings.setSpeakReplies(!aloud) }, app.settings::setUserName, nav::openPart),
            )
        }
    }
}

/** Live use over other apps (ADR-0105): how long, where the hands work, and what a touch means. */
@Composable
internal fun LiveUseView(
    minutes: Int,
    quick: Boolean,
    behind: Boolean,
    touch: Boolean,
    onMinutes: (Int) -> Unit = {},
    onQuick: (Boolean) -> Unit = {},
    onBehind: (Boolean) -> Unit = {},
    onTouch: (Boolean) -> Unit = {},
) {
    Column {
        MoneyText(stringResource(R.string.live_set_said))
        PlainSlider(stringResource(R.string.live_set_minutes), minutes, AppSettings.LIVE_MINUTES, onValue = onMinutes)
        PlainSwitch(stringResource(R.string.live_set_quick), stringResource(R.string.live_set_quick_sub), quick, onChange = onQuick)
        PlainSwitch(stringResource(R.string.live_set_behind), stringResource(R.string.live_set_behind_sub), behind, onChange = onBehind)
        PlainSwitch(stringResource(R.string.live_set_touch), stringResource(R.string.live_set_touch_sub), touch, last = true, onChange = onTouch)
    }
}

/** A word of the opening sentence that opens a sheet: the ways it can go and the one in force. */
internal class TalkWord(
    val choices: List<String>,
    val chosen: Int,
    val onPick: (Int) -> Unit,
)

/** The rest of what the page says. */
internal class TalkVoice(
    /** A question asked by voice is answered aloud. */
    val aloud: Boolean,
    val name: String,
    /** Chats left alone for thirty days go to the archive. */
    val archive: Boolean,
    /** Which assistant the phone opens now. */
    val role: String,
)

internal class TalkActs(
    val aloud: () -> Unit = {},
    val name: (String) -> Unit = {},
    val part: (SettingsPart) -> Unit = {},
)

private enum class TalkAsk { STYLE, LANGUAGE, NAME }

@Composable
internal fun TalkView(
    style: TalkWord,
    language: TalkWord?,
    voice: TalkVoice,
    acts: TalkActs,
) {
    val locale = LocalConfiguration.current.locales[0]
    val styleTitle = stringResource(R.string.talk_personality)
    val languageTitle = stringResource(R.string.talk_language)
    val nameTitle = stringResource(R.string.settings_user_name)
    val focus = LocalSettingsFocus.current
    // A search hit opens the choice it asked for.
    var asking by rememberSaveable {
        mutableStateOf(
            when (focus) {
                styleTitle -> TalkAsk.STYLE
                languageTitle -> TalkAsk.LANGUAGE.takeIf { language != null }
                nameTitle -> TalkAsk.NAME
                else -> null
            },
        )
    }
    Column {
        PageSaid(
            listOfNotNull(
                said(stringResource(R.string.talk_style), style.choices[style.chosen].replaceFirstChar { it.lowercase(locale) }) { asking = TalkAsk.STYLE },
                language?.let {
                    said(
                        stringResource(R.string.talk_app_language),
                        if (it.chosen == 0) stringResource(R.string.talk_word_phone_language) else it.choices[it.chosen],
                    ) { asking = TalkAsk.LANGUAGE }
                },
                said(stringResource(R.string.talk_aloud), stringResource(if (voice.aloud) R.string.talk_word_aloud else R.string.talk_word_silent), acts.aloud),
                nameSaid(voice.name) { asking = TalkAsk.NAME },
            ),
            Modifier.searchAnchor(stringResource(R.string.set_speak)),
        )
        PlainDoor(stringResource(R.string.talk_part_voice), stringResource(R.string.talk_part_voice_text)) { acts.part(SettingsPart.TALK_VOICE) }
        PlainDoor(stringResource(R.string.live_set_title), stringResource(R.string.live_set_door)) { acts.part(SettingsPart.TALK_LIVE) }
        PlainDoor(stringResource(R.string.assistant_role_title), voice.role) { acts.part(SettingsPart.TALK_ROLE) }
        PlainDoor(
            stringResource(R.string.talk_archive_title),
            stringResource(if (voice.archive) R.string.talk_old_away else R.string.talk_old_stay),
            last = true,
        ) { acts.part(SettingsPart.TALK_OLD) }
    }
    val close = { asking = null }
    when (asking) {
        TalkAsk.STYLE ->
            AskSheet(styleTitle, close) {
                TalkWays(style, close)
                MoneyNote(stringResource(R.string.talk_personality_hint), Modifier.padding(top = Space.sm))
            }
        TalkAsk.LANGUAGE -> if (language != null) AskSheet(languageTitle, close) { TalkWays(language, close) }
        TalkAsk.NAME ->
            NameDialog(voice.name, close) {
                close()
                acts.name(it)
            }
        null -> Unit
    }
}

@Composable
internal fun TalkWays(
    word: TalkWord,
    onDone: () -> Unit,
) = word.choices.forEachIndexed { i, way ->
    AskChoice(way, null, i == word.chosen, last = i == word.choices.lastIndex) {
        onDone()
        word.onPick(i)
    }
}

@Composable
private fun VoiceSection(app: ClaventApp) {
    val silence by app.settings.sendOnSilence.collectAsState()
    val handsFree by app.settings.handsFree.collectAsState()
    PlainSection(stringResource(R.string.talk_voice_title)) {
        ReadVoiceLines(app)
        PlainSwitch(
            stringResource(R.string.voice_silence_send),
            stringResource(R.string.voice_silence_send_desc),
            silence,
            onChange = app.settings::setSendOnSilence,
        )
        PlainSwitch(
            stringResource(R.string.voice_hands_free),
            stringResource(R.string.voice_hands_free_desc),
            handsFree,
            last = true,
            onChange = app.settings::setHandsFree,
        )
    }
}

/** ADR-0052: who reads the answers. Android, the built-in Piper voice (choosing it downloads it), one the user brought, or a service. */
@Composable
private fun ReadVoiceLines(app: ClaventApp) {
    val choice by app.settings.readVoice.collectAsState()
    val piper by app.piperVoice.state.collectAsState()
    val sample = stringResource(R.string.voice_read_sample)
    val custom by app.piperVoice.selected.collectAsState()
    val picks by app.settings.capabilityPicks.collectAsState()
    val remote = picks.pick(Capability.TEXT_TO_SPEECH)
    val builtin = custom == null && choice == ReadVoice.PIPER
    val open = LocalOpenSettingsPage.current
    val bank = app.piperVoice.imports
    var voices by remember { mutableStateOf(bank.list()) }

    fun read(voice: ReadVoice) {
        app.voice.stopSpeaking()
        app.settings.setCapabilityPick(Capability.TEXT_TO_SPEECH, null)
        app.settings.setReadVoice(voice)
    }
    val names = listOf(stringResource(R.string.voice_read_android), stringResource(R.string.voice_read_piper)) + voices.map { it.name }
    val chosen =
        when {
            remote != null -> -1
            builtin -> 1
            choice == ReadVoice.ANDROID -> 0
            else -> voices.indexOf(custom).let { if (it < 0) -1 else it + 2 }
        }
    PlainPick(stringResource(R.string.voice_read_title), names, chosen, stringResource(R.string.voice_read_desc), last = true) { i ->
        app.piperVoice.select(voices.getOrNull(i - 2))
        read(if (i == 0) ReadVoice.ANDROID else ReadVoice.PIPER)
        if (i == 1) app.piperVoice.download()
    }
    Column(Modifier.padding(start = Space.lg)) {
        if (builtin || piper != PiperState.Missing) {
            BuiltinVoice(
                piper,
                onListen = if (builtin && remote == null) ({ app.voice.speak(sample) }) else null,
                onDelete = {
                    if (builtin) app.settings.setReadVoice(ReadVoice.ANDROID)
                    app.piperVoice.delete()
                },
                onRetry = app.piperVoice::download,
            )
        }
        voices.forEach { voice ->
            val active = remote == null && choice == ReadVoice.PIPER && custom == voice
            MoneyLine(voice.name, last = true)
            PlainActs {
                if (active) MoneyGo(stringResource(R.string.voice_read_listen), Modifier) { app.voice.speak(sample) }
                MoneyGo(stringResource(R.string.voice_read_delete), Modifier, Cp.colors.error) {
                    if (custom == voice) {
                        app.voice.stopSpeaking()
                        app.settings.setReadVoice(ReadVoice.ANDROID)
                        app.piperVoice.select(null)
                    }
                    voices = voices - voice
                    app.scope.launch(Dispatchers.IO) { runCatching { bank.remove(voice) } }
                }
            }
        }
        PlainLine(
            stringResource(R.string.capability_tts_title),
            remote?.let { it.model + "\n" + stringResource(R.string.capability_tts_desc) } ?: stringResource(R.string.voice_cloud_hint),
            stringResource(R.string.voice_cloud_pick),
            last = true,
        ) { open(SettingsPage.MODELS) }
        if (remote != null) MoneyGo(stringResource(R.string.voice_read_listen), Modifier) { app.voice.speak(sample) }
        ImportVoice(app) { voices = bank.list() }
    }
    HorizontalDivider(color = Cp.colors.border)
}

@Composable
private fun BuiltinVoice(
    piper: PiperState,
    onListen: (() -> Unit)?,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
) {
    MoneyLine(
        stringResource(R.string.voice_read_piper),
        when (piper) {
            PiperState.Missing -> stringResource(R.string.voice_read_missing, (PiperCatalog.TOTAL_BYTES / MB).toInt())
            is PiperState.Downloading -> stringResource(R.string.voice_read_downloading, piper.percent)
            PiperState.Ready -> stringResource(R.string.voice_read_ready)
            PiperState.Failed -> stringResource(R.string.voice_read_failed)
        },
        last = true,
    )
    PlainActs {
        when (piper) {
            PiperState.Ready -> {
                if (onListen != null) MoneyGo(stringResource(R.string.voice_read_listen), Modifier, onClick = onListen)
                MoneyGo(stringResource(R.string.voice_read_delete), Modifier, Cp.colors.error, onDelete)
            }
            PiperState.Failed, PiperState.Missing -> MoneyGo(stringResource(R.string.voice_read_retry), Modifier, onClick = onRetry)
            is PiperState.Downloading -> Unit
        }
    }
}

/** A Piper voice the user brings as a file. */
@Composable
private fun ImportVoice(
    app: ClaventApp,
    onDone: () -> Unit,
) {
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                scope.launch {
                    busy = true
                    failed =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                requireNotNull(app.contentResolver.openInputStream(uri)).use(app.piperVoice.imports::install)
                            }.isFailure
                        }
                    onDone()
                    busy = false
                }
            }
        }
    MoneyNote(stringResource(R.string.voice_zip_hint))
    if (failed) Text(stringResource(R.string.voice_zip_error), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
    DiagGo(stringResource(if (busy) R.string.voice_importing else R.string.voice_import), enabled = !busy) {
        picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }
}

/** Spec 2026-12-06 (round 3): the full-screen voice mode. */
@Composable
private fun VoiceModeSection(app: ClaventApp) {
    val narration by app.settings.narration.collectAsState()
    val voiceApproval by app.settings.voiceApproval.collectAsState()
    val showScreen by app.settings.voiceShowScreen.collectAsState()
    val bargeIn by app.settings.bargeIn.collectAsState()
    val wake by app.settings.wakeWord.collectAsState()
    val context = LocalContext.current
    val levels =
        listOf(
            Triple(Narration.EVERY, R.string.voice_narration_every, R.string.voice_narration_every_sample),
            Triple(Narration.SHORT, R.string.voice_narration_short, R.string.voice_narration_short_sample),
            Triple(Narration.RESULT, R.string.voice_narration_result, R.string.voice_narration_result_sample),
        )
    val level = levels.indexOfFirst { it.first == narration }
    val askMic =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            app.settings.setWakeWord(granted)
            WakeWordService.sync(context)
        }
    PlainSection(stringResource(R.string.voice_mode_title)) {
        // The detail is what the chosen level sounds like.
        PlainPick(stringResource(R.string.voice_narration_title), levels.map { stringResource(it.second) }, level, stringResource(levels[level].third)) {
            app.settings.setNarration(levels[it].first)
        }
        PlainSwitch(
            stringResource(R.string.voice_approval_title),
            stringResource(R.string.voice_approval_desc),
            voiceApproval,
            onChange = app.settings::setVoiceApproval,
        )
        PlainSwitch(
            stringResource(R.string.voice_show_screen),
            stringResource(R.string.voice_show_screen_desc),
            showScreen,
            onChange = app.settings::setVoiceShowScreen,
        )
        PlainSwitch(stringResource(R.string.voice_barge_in), stringResource(R.string.voice_barge_in_desc), bargeIn, onChange = app.settings::setBargeIn)
        PlainSwitch(stringResource(R.string.wake_title), stringResource(R.string.wake_desc), wake, last = true) { on ->
            if (on && !WakeWordService.micGranted(context)) {
                askMic.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                app.settings.setWakeWord(on)
                WakeWordService.sync(context)
            }
        }
    }
}

/** Which assistant the phone opens; read again on return from its page. */
@Composable
private fun rememberAssistRole(): Pair<AssistRole.State, String?> {
    val context = LocalContext.current
    var role by remember { mutableStateOf(AssistRole.read(context)) }
    LifecycleResumeEffect(Unit) {
        role = AssistRole.read(context)
        onPauseOrDispose { }
    }
    return role
}

@Composable
private fun assistantRoleState(role: Pair<AssistRole.State, String?>): String {
    val (state, other) = role
    return when {
        state == AssistRole.State.CLAVENT -> stringResource(R.string.assistant_role_done)
        other != null -> stringResource(R.string.assistant_role_current, other)
        else -> stringResource(R.string.assistant_role_none)
    }
}

/** ADR-0053 (maket 2 #5): the app as the phone's assistant; the system page decides, we only show where things stand. */
@Composable
private fun AssistantRolePart() {
    val context = LocalContext.current
    val role = rememberAssistRole()
    val state = role.first
    val ours = state == AssistRole.State.CLAVENT
    Column {
        PlainLine(
            stringResource(R.string.assistant_role_row),
            assistantRoleState(role),
            stringResource(if (ours) R.string.assistant_role_open_there else R.string.talk_role_take),
            last = true,
        ) { context.startActivity(if (ours) AssistRole.powerKeyIntent() else AssistRole.settingsIntent(context)) }
        if (ours) MoneyNote(stringResource(R.string.assistant_role_hyperos))
    }
}

/** The 30-day archive, and deleting what is older than that. Running chats are kept. */
@Composable
private fun OldChatsPart(app: ClaventApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val archive by app.settings.autoArchive.collectAsState()
    Column {
        PlainSwitch(stringResource(R.string.talk_archive), stringResource(R.string.talk_archive_hint), archive, onChange = app.settings::setAutoArchive)
        PlainAsk(
            stringResource(R.string.history_clean_old),
            stringResource(R.string.history_clean_desc),
            stringResource(R.string.history_delete),
            last = true,
        ) {
            val keep = app.chat.runs.value.mapNotNull { it.sessionId }.toSet()
            scope.launch {
                val n = withContext(Dispatchers.IO) { app.chat.history.deleteOlderThan(OLD_CHAT_DAYS, keep) }
                Toast.makeText(context, context.resources.getQuantityString(R.plurals.chats_deleted, n, n), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
