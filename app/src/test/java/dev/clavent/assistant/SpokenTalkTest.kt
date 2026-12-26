package dev.clavent.assistant

import androidx.compose.runtime.snapshots.Snapshot
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.policy.ApprovalCenter
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The spoken chat's loop, without a screen, a microphone or a model. */
@OptIn(ExperimentalCoroutinesApi::class)
class SpokenTalkTest {
    private class Voice : TalkVoice {
        override val state = MutableStateFlow(VoiceState.IDLE)
        override var speechDetected = false
        override var onBargeIn: (() -> Unit)? = null
        override var onSpeechCut: (() -> Unit)? = null
        val said = mutableListOf<String>()
        var takes = 0
        private var final: ((String) -> Unit)? = null
        private var failed: ((VoiceError) -> Unit)? = null
        private var done: (() -> Unit)? = null

        override fun startListening(
            onPartial: (String) -> Unit,
            onFinal: (String) -> Unit,
            onError: (VoiceError) -> Unit,
        ) {
            stopSpeaking()
            takes++
            final = onFinal
            failed = onError
            state.value = VoiceState.LISTENING
        }

        fun hears(text: String) = take()?.first?.invoke(text)

        fun fails(error: VoiceError) = take()?.second?.invoke(error)

        private fun take(): Pair<((String) -> Unit)?, ((VoiceError) -> Unit)?>? {
            if (state.value != VoiceState.LISTENING) return null
            val now = final to failed
            cancelListening()
            return now
        }

        override fun finishListening() = Unit

        override fun cancelListening() {
            final = null
            failed = null
            if (state.value == VoiceState.LISTENING) state.value = VoiceState.IDLE
        }

        override fun speak(
            text: String,
            onDone: () -> Unit,
        ) {
            cancelListening()
            said += text
            done = onDone
            state.value = VoiceState.SPEAKING
        }

        override fun speakLocal(
            text: String,
            onDone: () -> Unit,
        ) = speak(text, onDone)

        /** The line was read to its end. */
        fun ends() {
            val d = done
            done = null
            state.value = VoiceState.IDLE
            d?.invoke()
        }

        override fun stopSpeaking() {
            if (state.value == VoiceState.SPEAKING) ends()
        }

        override fun endSpeech() = Unit
    }

    private class Desk(private val clock: () -> Long) : TalkDesk {
        override val items = MutableStateFlow(emptyList<ChatItem>())
        override val busy = MutableStateFlow(false)
        override val pending = MutableStateFlow(emptyList<ApprovalCenter.Pending>())
        override val narration = MutableStateFlow(Narration.RESULT)
        override val voiceApproval = MutableStateFlow(true)
        override val bargeIn = MutableStateFlow(true)
        var allowed = true
        var asked = 0
        var keyguard = false
        var stops = 0
        var closed = false
        val sent = mutableListOf<String>()
        val resolved = mutableListOf<Pair<Int, Boolean>>()

        override fun mayHear() = allowed

        override fun askToHear() {
            asked++
        }

        override fun locked() = keyguard

        override fun send(text: String) {
            sent += text
            items.value += ChatItem.User("u${sent.size}", text)
            busy.value = true
        }

        override fun stop() {
            stops++
            busy.value = false
        }

        override fun resolve(
            id: Int,
            allow: Boolean,
        ) {
            resolved += id to allow
            pending.value = pending.value.filterNot { it.id == id }
        }

        override fun words(id: Int) = NAMES[id] ?: "?"

        override fun close() {
            closed = true
        }

        override fun now() = clock()

        fun answers(text: String) {
            items.value += ChatItem.Assistant("a${items.value.size}", text)
            busy.value = false
        }
    }

    private class Stage(private val scope: TestScope) {
        val voice = Voice()
        val desk = Desk { scope.testScheduler.currentTime }
        val talk = SpokenTalk(voice, desk)

        /** Everything that follows from what was just done. */
        fun settle() =
            repeat(ROUNDS) {
                Snapshot.sendApplyNotifications()
                scope.runCurrent()
            }

        fun does(act: Stage.() -> Unit) {
            act()
            settle()
        }
    }

    private fun talk(
        before: Stage.() -> Unit = {},
        play: Stage.() -> Unit,
    ) = runTest {
        val stage = Stage(this).apply(before)
        val life = launch { stage.talk.run(autoListen = true) }
        stage.settle()
        stage.play()
        stage.talk.end()
        life.cancel()
    }

    private fun card(tool: String = "sms_send") = ApprovalCenter.Pending(7, tool, "Mesaj gitsin mi?", "Ali: geliyorum", CompletableDeferred())

    @Test fun `it hears, sends, reads the reply and listens again`() =
        talk {
            assertEquals(VoiceState.LISTENING, voice.state.value)
            does { voice.hears("hava nasıl") }
            assertTrue(desk.sent.single().startsWith("hava nasıl"))
            does { desk.answers("Hava güneşli.") }
            assertEquals(listOf("Hava güneşli."), voice.said)
            does { voice.ends() }
            assertEquals(VoiceState.LISTENING, voice.state.value)
        }

    @Test fun `without the permission it asks, and says so when refused`() =
        talk(before = { desk.allowed = false }) {
            assertEquals(1, desk.asked)
            assertEquals(0, voice.takes)
            does { talk.allowed(false) }
            assertEquals(VoiceError.PERMISSION, talk.error)
            does { talk.allowed(true) }
            assertEquals(1, voice.takes)
        }

    @Test fun `goodbye closes it, a request before goodbye is answered first`() {
        talk {
            does { voice.hears("tamam Clavent") }
            assertTrue(desk.closed)
            assertTrue(desk.sent.isEmpty())
        }
        talk {
            does { voice.hears("alarm kur tamam Clavent") }
            assertFalse(desk.closed)
            does { desk.answers("Kuruldu.") }
            does { voice.ends() }
            assertTrue(desk.closed)
        }
    }

    @Test fun `silence keeps it open for ten seconds`() =
        runTest {
            val stage = Stage(this)
            val life = launch { stage.talk.run(autoListen = true) }
            stage.settle()
            advanceTimeBy(4_000)
            stage.does { voice.fails(VoiceError.SILENCE) }
            assertEquals(VoiceState.LISTENING, stage.voice.state.value)
            advanceTimeBy(7_000)
            stage.does { voice.fails(VoiceError.SILENCE) }
            assertEquals(VoiceState.IDLE, stage.voice.state.value)
            life.cancel()
        }

    @Test fun `a stop word ends the running job, other words are not sent`() =
        runTest {
            val stage = Stage(this)
            val life = launch { stage.talk.run(autoListen = true) }
            stage.settle()
            stage.does { voice.hears("uzun bir iş yap") }
            assertEquals(VoiceState.IDLE, stage.voice.state.value)
            advanceTimeBy(1_000)
            stage.settle()
            assertEquals(VoiceState.LISTENING, stage.voice.state.value)
            stage.does { voice.hears("bugün hava güzel") }
            assertEquals(1, stage.desk.sent.size)
            advanceTimeBy(1_000)
            stage.settle()
            stage.does { voice.hears("dur") }
            assertEquals(1, stage.desk.stops)
            life.cancel()
        }

    @Test fun `a recogniser that keeps failing is not started for a stop word again`() =
        runTest {
            val stage = Stage(this)
            val life = launch { stage.talk.run(autoListen = true) }
            stage.settle()
            stage.does { voice.hears("uzun bir iş yap") }
            repeat(6) {
                advanceTimeBy(1_000)
                stage.settle()
                stage.does { voice.fails(VoiceError.UNKNOWN) }
            }
            assertEquals("one for the request, three for the stop word", 4, stage.voice.takes)
            life.cancel()
        }

    @Test fun `talking over the reply hushes it and what is said becomes the next request`() =
        talk {
            does { voice.hears("anlat") }
            does { desk.answers("Uzun bir cevap.") }
            does { voice.onBargeIn!!() }
            assertEquals(VoiceState.LISTENING, voice.state.value)
            does { voice.hears("başka bir şey sor") }
            assertEquals(2, desk.sent.size)
            assertEquals("the cut reply is not read again", 1, voice.said.size)
        }

    @Test fun `it can be talked over only while the setting is on`() =
        talk(before = { desk.bargeIn.value = false }) {
            assertNull(voice.onBargeIn)
            does { desk.bargeIn.value = true }
            assertNotNull(voice.onBargeIn)
            does { desk.bargeIn.value = false }
            assertNull(voice.onBargeIn)
        }

    @Test fun `a cough does not cost the answer`() =
        runTest {
            val stage = Stage(this)
            val life = launch { stage.talk.run(autoListen = true) }
            stage.settle()
            stage.does { voice.hears("anlat") }
            stage.does { desk.answers("Uzun bir cevap.") }
            stage.does { voice.onBargeIn!!() }
            advanceTimeBy(3_000)
            stage.settle()
            assertEquals(listOf("Uzun bir cevap.", "Uzun bir cevap."), stage.voice.said)
            life.cancel()
        }

    @Test fun `a card is read once and one whole word answers it`() =
        talk {
            does { desk.pending.value = listOf(card()) }
            assertEquals(listOf("Mesaj gitsin mi?. Ali: geliyorum. ask"), voice.said)
            does { voice.ends() }
            does { voice.hears("belki") }
            assertEquals("unclear", voice.said.last())
            does { voice.ends() }
            does { voice.hears("gönder") }
            assertEquals(listOf(7 to true), desk.resolved)
            assertEquals("yes", voice.said.last())
        }

    @Test fun `a locked phone never takes a spoken yes`() =
        talk(before = { desk.keyguard = true }) {
            does { desk.pending.value = listOf(card()) }
            does { voice.ends() }
            does { voice.hears("onaylıyorum") }
            assertTrue(desk.resolved.isEmpty())
            assertEquals("locked", voice.said.last())
        }

    @Test fun `with answers by voice off the card is only read`() =
        talk(before = { desk.voiceApproval.value = false }) {
            val before = voice.takes
            does { desk.pending.value = listOf(card()) }
            does { voice.ends() }
            assertEquals(before, voice.takes)
            assertEquals(1, voice.said.size)
        }

    @Test fun `silenced replies are not read, the talk goes on by hand`() =
        talk {
            does { talk.onAloud() }
            assertTrue(talk.muted)
            does { talk.onMic() }
            does { voice.hears("hava nasıl") }
            does { desk.answers("Hava güneşli.") }
            assertTrue(voice.said.isEmpty())
        }

    @Test fun `once the screen is gone nothing listens or speaks`() =
        talk {
            does { voice.hears("anlat") }
            does { talk.end() }
            assertNull(voice.onBargeIn)
            does { desk.answers("Geç kalan cevap.") }
            assertTrue(voice.said.isEmpty())
            assertEquals(VoiceState.IDLE, voice.state.value)
        }

    private companion object {
        const val ROUNDS = 4
        val NAMES =
            mapOf(
                R.string.voice_approval_ask to "ask",
                R.string.voice_approval_yes to "yes",
                R.string.voice_approval_no to "no",
                R.string.voice_approval_unclear to "unclear",
                R.string.voice_approval_locked to "locked",
                R.string.voice_approval_money to "money",
            )
    }
}
