@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.clavent.live

import dev.clavent.mcp.Effect
import dev.clavent.voice.VoiceError
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One microphone and one loudspeaker taking turns, without a voice service. */
class PhoneVoiceTest {
    private class Phone : PhoneSpeech {
        var partial: ((String) -> Unit)? = null
        var final: ((String) -> Unit)? = null
        var error: ((VoiceError) -> Unit)? = null
        var opened = 0
        val spoken = mutableListOf<Pair<String, Boolean>>()
        var done: (() -> Unit)? = null
        override var speechDetected = false
        override var alternatives = emptyList<String>()
        val open get() = final != null

        override fun listen(
            onPartial: (String) -> Unit,
            onFinal: (String) -> Unit,
            onError: (VoiceError) -> Unit,
        ) {
            opened++
            partial = onPartial
            final = onFinal
            error = onError
        }

        private fun shut() {
            partial = null
            final = null
            error = null
        }

        override fun stopListening() = shut()

        override fun speak(
            text: String,
            exact: Boolean,
            onDone: () -> Unit,
        ) {
            assertFalse("Clavent must not listen to itself", open)
            spoken += text to exact
            done = onDone
        }

        override fun endSpeech() = Unit

        override fun stopSpeaking() {
            done = null
        }

        fun hears(text: String) = final!!.also { shut() }(text)

        fun fails(why: VoiceError) = error!!.also { shut() }(why)

        fun finishes() = done!!.also { done = null }()
    }

    private val phone = Phone()

    private suspend fun TestScope.voice() = PhoneVoice(backgroundScope, phone, PhoneLines("sende", "olmadı")).let { it to it.open(START) }

    private fun LiveLink.news(): List<LiveEvent> = generateSequence { events.tryReceive().getOrNull() }.toList()

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test fun `what is heard goes to the talk and the microphone opens again`() =
        runTest {
            val (_, link) = voice()
            phone.partial!!("iki")
            phone.hears("iki lahmacun")
            assertEquals(
                listOf(LiveEvent.UserSpeaking, LiveEvent.UserSaid("iki", false), LiveEvent.UserSaid("iki lahmacun", true)),
                link.news(),
            )
            assertFalse(phone.open)
            wait(PhoneVoice.GAP_MS)
            assertTrue(phone.open)
        }

    @Test fun `it speaks sentence after sentence and listens when it is done`() =
        runTest {
            val (voice, _) = voice()
            var quiet = 0
            voice.onQuiet = { quiet++ }
            voice.say("1", "Bir.")
            voice.say("1", "İki.")
            assertEquals(listOf("Bir."), phone.spoken.map { it.first })
            phone.finishes()
            assertEquals(listOf("Bir.", "İki."), phone.spoken.map { it.first })
            assertEquals(0, quiet)
            phone.finishes()
            assertEquals(1, quiet)
            assertTrue(phone.open)
        }

    @Test fun `it never talks over a sentence of the user`() =
        runTest {
            val (voice, _) = voice()
            phone.partial!!("bir de")
            voice.say("1", "Ekledim.")
            assertTrue(phone.spoken.isEmpty())
            phone.hears("bir de ayran")
            wait(PhoneVoice.GAP_MS)
            assertEquals(listOf("Ekledim."), phone.spoken.map { it.first })
        }

    @Test fun `a cough lets the cut sentence go on`() =
        runTest {
            val (voice, link) = voice()
            voice.say("1", "Uzun bir cümle.")
            voice.cut()
            assertTrue(phone.open)
            wait(PhoneVoice.FALSE_CUT_MS + 1)
            assertTrue(LiveEvent.FalseStart in link.news())
            assertTrue(voice.resume())
            assertEquals("Uzun bir cümle.", phone.spoken.last().first)
        }

    @Test fun `a request becomes one call with the user's words`() =
        runTest {
            val (_, link) = voice()
            link.send(LiveCommand.Ask("Ayran ekle"))
            val call = (link.news().single() as LiveEvent.Call).call
            assertEquals(PhoneVoice.ASK, call.tool)
            assertEquals("Ayran ekle", call.args.getValue(PhoneVoice.TEXT).jsonPrimitive.content)
        }

    @Test fun `what else may have been said goes with the request, also after another take`() =
        runTest {
            val (_, link) = voice()
            phone.alternatives = listOf("bayram ekle")
            phone.hears("ayran ekle")
            link.news()
            link.send(LiveCommand.Ask("ayran ekle"))
            val call = (link.news().single() as LiveEvent.Call).call
            assertEquals("[\"bayram ekle\"]", call.args.getValue(PhoneVoice.OTHERS).toString())
        }

    @Test fun `words the running request takes are no request of their own`() =
        runTest {
            val (voice, link) = voice()
            voice.join = { text, _ -> text == "bir de ayran" }
            link.send(LiveCommand.Ask("bir de ayran"))
            assertTrue(link.news().isEmpty())
        }

    @Test fun `a failure that said nothing is told, one that was explained is not told twice`() =
        runTest {
            val (_, link) = voice()
            link.send(LiveCommand.Result("1", "x", Effect.FAILED))
            assertEquals(listOf(LiveEvent.Speech("1", "olmadı"), LiveEvent.TurnDone), link.news())
            link.send(LiveCommand.Line("2", "Sayfa açılmadı."))
            link.send(LiveCommand.Result("2", "x", Effect.FAILED))
            assertEquals(listOf(LiveEvent.Speech("2", "Sayfa açılmadı."), LiveEvent.TurnDone), link.news())
        }

    @Test fun `silence is no failure, a broken recogniser is after five times`() =
        runTest {
            val (_, link) = voice()
            repeat(20) {
                phone.fails(VoiceError.SILENCE)
                wait(PhoneVoice.GAP_MS)
            }
            assertTrue(link.news().none { it is LiveEvent.Failed })
            repeat(PhoneVoice.MAX_FAILURES) {
                phone.fails(VoiceError.entries.first { it != VoiceError.SILENCE && it != VoiceError.PERMISSION })
                wait(20_000)
            }
            assertEquals(LiveEvent.Failed(LiveFailure.NETWORK), link.news().last())
        }

    @Test fun `without the permission the talk ends at once`() =
        runTest {
            val (_, link) = voice()
            phone.fails(VoiceError.PERMISSION)
            assertEquals(LiveEvent.Failed(LiveFailure.AUTH), link.news().last())
        }

    @Test fun `muted it does not listen, also after speaking`() =
        runTest {
            val (voice, _) = voice()
            voice.mute(true)
            assertFalse(phone.open)
            voice.say("1", "Bir.")
            phone.finishes()
            wait(5_000)
            assertFalse(phone.open)
            voice.mute(false)
            assertTrue(phone.open)
        }

    @Test fun `an answer for a card is not a request`() =
        runTest {
            val (voice, link) = voice()
            voice.cardAnswer = { it == "evet" }
            phone.hears("evet")
            assertEquals(listOf(LiveEvent.FalseStart), link.news())
        }

    @Test fun `a card's question is read as it is and the cut sentence comes after it`() =
        runTest {
            val (voice, _) = voice()
            voice.say("1", "Sepete bakıyorum.")
            voice.readAside("Gönderilsin mi?")
            assertEquals("Gönderilsin mi?" to true, phone.spoken.last())
            phone.finishes()
            assertEquals("Sepete bakıyorum." to false, phone.spoken.last())
        }

    @Test fun `a microphone another part of the app took is opened again`() =
        runTest {
            val (voice, _) = voice()
            repeat(PhoneVoice.LOST_CHECKS) { voice.check(reallyOpen = false) }
            wait(PhoneVoice.GAP_MS)
            assertEquals(2, phone.opened)
        }

    @Test fun `closed it neither listens nor speaks`() =
        runTest {
            val (voice, link) = voice()
            voice.say("1", "Bir.")
            link.close()
            wait(10_000)
            assertFalse(phone.open)
            voice.say("1", "İki.")
            assertEquals(1, phone.spoken.size)
        }

    private companion object {
        val START = LiveStart("", emptyList(), null, "")
    }
}
