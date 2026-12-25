@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.clavent.live

import android.content.Context
import dev.clavent.R
import dev.clavent.mcp.ChatTurns
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.TaskCalls
import dev.clavent.policy.WorkMode
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.voice.VoiceError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** What a spoken word may do to an approval card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class LiveCardsTest {
    private val app = RuntimeEnvironment.getApplication() as Context
    private val center =
        ApprovalCenter(
            app,
            taskCalls = TaskCalls(),
            workMode = { WorkMode.ASK },
            chatTurns = ChatTurns(),
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = R.string.channel_approvals,
            allowRes = R.string.approve_allow,
            denyRes = R.string.approve_deny,
        ).apply {
            setFull(false)
            quiet.clear()
        }

    private object Silent : PhoneSpeech {
        val read = mutableListOf<String>()
        override val speechDetected = false

        override fun listen(
            onPartial: (String) -> Unit,
            onFinal: (String) -> Unit,
            onError: (VoiceError) -> Unit,
        ) = Unit

        override fun stopListening() = Unit

        override fun speak(
            text: String,
            exact: Boolean,
            onDone: () -> Unit,
        ) {
            read += text
        }

        override fun endSpeech() = Unit

        override fun stopSpeaking() = Unit
    }

    /** Asks for [tool], says [word]; the answer the card got, or null while it still waits. */
    private fun said(
        tool: String,
        word: String,
        mark: CoroutineContext = EmptyCoroutineContext,
        detail: String = "Ayrıntı",
    ): Boolean? =
        runBlocking {
            Silent.read.clear()
            val voice = PhoneVoice(this, Silent, PhoneLines("", ""))
            val link = voice.open(LiveStart("", emptyList(), null, ""))
            val cards = LiveCards(center, voice, { true }, { false }, app::getString)
            val ask =
                async(Dispatchers.Default) {
                    withContext(mark) { center.request(tool, "Başlık", detail) }
                }
            val card = withTimeout(30_000) { center.pending.first { it.isNotEmpty() } }.first()
            cards.show(card)
            assertTrue(Silent.read.single().startsWith("Başlık. $detail."))
            assertTrue(checkNotNull(voice.cardAnswer)(word))
            val answer = if (card.answer.isCompleted) ask.await() else null
            if (answer == null) {
                center.resolve(card.id, false)
                ask.await()
            }
            link.close()
            answer
        }

    @Test fun `a message goes with a spoken yes and stays with a spoken no`() {
        assertEquals(true, said("sms_send", "Gönder", TaskCalls.Outward()))
        assertEquals(false, said("sms_send", "Hayır"))
    }

    @Test fun `a button that spends or erases waits for a hand, another one does not`() {
        assertEquals(null, said("screen_tap", "Onaylıyorum", detail = "Dokun: Satın al"))
        assertEquals(null, said("screen_tap", "Onaylıyorum", detail = "Dokun: Sil"))
        assertEquals(true, said("screen_tap", "Onaylıyorum", detail = "Dokun: Silinenler klasörü"))
        assertEquals(true, said("sms_send", "Onaylıyorum", detail = "Sipariş yolda"))
    }

    @Test fun `money and what must be asked wait for a hand`() {
        assertEquals(null, said("bank_transfer", "Onaylıyorum"))
        assertEquals(null, said("screen_tap", "Onaylıyorum", TaskCalls.AlwaysAsk()))
        assertEquals(null, said("screen_tap", "Onaylıyorum", TaskCalls.Outward()))
        assertEquals(app.getString(R.string.live_say_tap), Silent.read.last())
        assertEquals(false, said("screen_tap", "Vazgeç", TaskCalls.AlwaysAsk()))
    }
}
