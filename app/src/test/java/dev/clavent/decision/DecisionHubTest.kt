package dev.clavent.decision

import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hub's gates: timeout, cap, privacy, live config (plan Task 3, Review Focus 1, 2, 4, 5). */
class DecisionHubTest {
    private class Fake(
        val delayMs: Long = 0,
        val answer: (List<Question>) -> Map<String, Answer> = { qs -> qs.filterIsInstance<Noul>().associate { it.id to NoulAnswer(0.0) } },
    ) : Decider {
        val calls = mutableListOf<List<Question>>()

        override suspend fun ask(
            state: JsonObject,
            questions: List<Question>,
        ): Map<String, Answer> {
            calls += questions
            delay(delayMs)
            return answer(questions)
        }
    }

    @Test fun deterministicToolRequestsSpendNoIntentCalls() =
        runBlocking {
            val fake = Fake()
            val h = hub(fake)
            assertFalse(h.beforeTurn("devam", null, emptyList(), midTask = true).chatOnly)
            assertFalse(h.beforeTurn("Takvim için hatırlat", null, emptyList()).chatOnly)
            assertFalse(h.beforeTurn("yes", "Send it?", emptyList()).chatOnly)
            assertTrue(fake.calls.isEmpty())
            assertTrue(h.beforeTurn("thanks", null, emptyList()).chatOnly)
            assertEquals(1, fake.calls.size)
        }

    private fun nodes(
        n: Int,
        className: String = "android.widget.TextView",
    ) = (0 until n).map { UiNode(className, "item $it", null, viewId = null, left = 0, top = it * 10, right = 100, bottom = it * 10 + 9) }

    private val on = DecisionConfig(enabled = true)

    private fun hub(
        fake: Fake,
        config: () -> DecisionConfig = { on },
        timeoutMs: Long = 1500,
    ) = DecisionHub(config, { fake }, timeoutMs).also { it.request = "open the first item" }

    @Test
    fun `hub returns null after the timeout`() =
        runBlocking {
            // The answer is far away, so a busy machine cannot blur which of the two came first.
            val fake = Fake(delayMs = 20_000)
            val started = System.currentTimeMillis()
            assertNull(hub(fake, timeoutMs = 200).screen("com.example", nodes(50), null, afterAction = false))
            assertTrue(System.currentTimeMillis() - started < 5_000)
        }

    @Test
    fun `hub returns at the timeout even when the call blocks`() =
        runBlocking {
            // HttpURLConnection reads ignore coroutine cancellation: the hub must not wait for them (Review Focus 1).
            val blocking =
                Decider { _, _ ->
                    Thread.sleep(8_000)
                    emptyMap()
                }
            val started = System.currentTimeMillis()
            val h = DecisionHub({ on }, { blocking }, 200).also { it.request = "x" }
            assertNull(h.screen("com.example", nodes(50), null, afterAction = false))
            assertTrue(System.currentTimeMillis() - started < 5_000)
        }

    @Test
    fun `elements past the question cap are never hidden`() =
        runBlocking {
            val fake = Fake()
            val verdict = hub(fake).screen("com.example", nodes(300), null, afterAction = false)!!
            assertTrue(verdict.hidden.isNotEmpty())
            assertTrue(verdict.hidden.all { it < DecisionRules.MAX_FILTER_QUESTIONS })
            assertTrue(fake.calls.single().count { it.id.startsWith(DecisionQuestions.FILTER_PREFIX) } <= DecisionRules.MAX_FILTER_QUESTIONS)
        }

    @Test
    fun `no call in a sensitive app`() =
        runBlocking {
            val fake = Fake()
            assertNull(hub(fake).screen("com.x8bit.bitwarden", nodes(50), null, afterAction = true))
            assertNull(hub(fake).describedTarget("com.x8bit.bitwarden", nodes(5), "unlock button"))
            assertEquals(0, fake.calls.size)
        }

    @Test
    fun `config is read on every call`() =
        runBlocking {
            val fake = Fake()
            var config = on
            val h = hub(fake, { config })
            h.screen("com.example", nodes(50), null, afterAction = false)
            config = config.copy(enabled = false)
            assertNull(h.screen("com.example", nodes(50), null, afterAction = false))
            assertFalse(h.chatOnly("hello", null))
            assertEquals(1, fake.calls.size)
        }

    @Test
    fun `screen state is skipped when a progress bar shows`() =
        runBlocking {
            val fake = Fake()
            val verdict = hub(fake).screen("com.example", nodes(3, "android.widget.ProgressBar"), null, afterAction = true)!!
            assertTrue(verdict.flags!!.loading)
            assertEquals(0, fake.calls.size)
        }

    @Test
    fun `short screens are not filtered`() =
        runBlocking {
            val fake = Fake()
            val verdict = hub(fake).screen("com.example", nodes(DecisionRules.FILTER_MIN_NODES), null, afterAction = false)
            assertEquals(0, fake.calls.size)
            assertTrue(verdict == null || verdict.hidden.isEmpty())
        }

    @Test
    fun `described tap picks an index only when sure`() =
        runBlocking {
            val sure =
                Fake { qs ->
                    qs.associate { q ->
                        q.id to if (q is Choice) ChoiceAnswer(mapOf(q.options.keys.elementAt(2) to 0.9)) else NoulAnswer(0.95)
                    }
                }
            val clickable = (0 until 5).map { UiNode("android.widget.Button", "b$it", null, viewId = null, left = 0, top = 0, right = 1, bottom = 1, clickable = true) }
            assertEquals(2, hub(sure).describedTarget("com.example", clickable, "the third button"))
            val unsure = Fake { qs -> qs.associate { q -> q.id to if (q is Choice) ChoiceAnswer(mapOf(q.options.keys.first() to 0.9)) else NoulAnswer(0.5) } }
            assertNull(hub(unsure).describedTarget("com.example", clickable, "the third button"))
        }

    @Test
    fun `a short reply in the middle of a phone task keeps the phone tools (A2)`() =
        runBlocking {
            val h = hub(Fake { qs -> qs.associate { it.id to NoulAnswer(0.05) } })
            assertFalse(h.beforeTurn("devam et", null, emptyList(), midTask = true).chatOnly)
            assertTrue(h.beforeTurn("thanks!", null, emptyList(), midTask = false).chatOnly)
        }

    @Test
    fun `a server that stops answering turns the model off once, with its reason (4c)`() =
        runBlocking {
            val reasons = mutableListOf<String>()
            var failing = true
            val h = DecisionHub({ on }, { Fake { qs -> if (failing) error("HTTP 503") else qs.associate { it.id to NoulAnswer(0.9) } } }, onUnreachable = { reasons += it })
            repeat(DecisionHub.UNREACHABLE_AFTER - 1) { h.beforeTurn("x", null, emptyList()) }
            failing = false
            h.beforeTurn("x", null, emptyList())
            failing = true
            repeat(DecisionHub.UNREACHABLE_AFTER - 1) { h.beforeTurn("x", null, emptyList()) }
            assertTrue("an answer in between resets the count", reasons.isEmpty())
            h.beforeTurn("x", null, emptyList())
            assertEquals(1, reasons.size)
            assertTrue(reasons.single(), reasons.single().contains("503"))
        }

    @Test
    fun `chat only follows the intent noul`() =
        runBlocking {
            assertTrue(hub(Fake { qs -> qs.associate { it.id to NoulAnswer(0.05) } }).chatOnly("thanks!", null))
            assertFalse(hub(Fake { qs -> qs.associate { it.id to NoulAnswer(0.4) } }).chatOnly("set an alarm", null))
        }

    @Test
    fun `proactive asks only when on and never for a finance app`() =
        runBlocking {
            val q = listOf(Noul("valuable", "Is it useful?", "yes", "no"))
            val state = kotlinx.serialization.json.buildJsonObject {}
            val fake = Fake()
            assertNull(hub(fake, config = { DecisionConfig(enabled = false) }).proactive("com.whatsapp", state, q))
            assertNull(hub(fake).proactive("com.garanti.cepsubesi", state, q))
            assertEquals(0, fake.calls.size)
            assertEquals(setOf("valuable"), hub(fake).proactive("com.whatsapp", state, q)!!.keys)
        }
}
