package dev.clavent.brain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The shell and the real Blood brain in one process; needs the library built for this machine (native/beyin/build.sh host). */
class BrainTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val seen = CopyOnWriteArrayList<BrainEvent>()
    private val open = CopyOnWriteArrayList<Brain>()
    private val none = JsonObject(emptyMap())

    @Before fun library() {
        if (java.lang.Boolean.getBoolean("clavent.requireBrain")) {
            check(BrainNative.available) { "Missing host brain. Run bash native/beyin/build.sh host" }
        }
        assumeTrue("no brain library for this machine", BrainNative.available)
    }

    @After fun end() {
        open.forEach { it.close() }
        scope.cancel()
    }

    private suspend fun brain(
        dir: File,
        tools: BrainTools = BrainTools { _, _, _ -> BrainDid("NO_CHANGE", "ok") },
        core: ((String) -> Unit) -> BrainCore = { BrainNative(dir, it) },
        model: BrainModel,
    ): Brain {
        val b = Brain(scope, model, tools, core)
        open += b
        scope.launch(start = CoroutineStart.UNDISPATCHED) { b.events.collect { seen += it } }
        b.start()
        return b
    }

    private suspend fun until(
        session: String,
        type: String,
        count: Int = 1,
    ): BrainEvent =
        withTimeout(20_000) {
            var found: BrainEvent? = null
            while (found == null) {
                found = seen.filter { it.session == session && it.type == type }.getOrNull(count - 1)
                if (found == null) delay(5)
            }
            found
        }

    private fun BrainEvent.word(name: String) = data[name]?.jsonPrimitive?.content

    @Test fun `a job goes from the words over a tool to the answer`() =
        runBlocking {
            val asked = CopyOnWriteArrayList<String>()
            val steps = AtomicInteger()
            val b =
                brain(
                    tmp.root,
                    tools = { _, _, call ->
                        asked += "${call.tool} ${call.arguments["day"]?.jsonPrimitive?.content}"
                        BrainDid("NO_CHANGE", "2 iş var")
                    },
                ) { _, _, messages, _ ->
                    if (steps.getAndIncrement() == 0) {
                        BrainSays("bakıyorum", listOf(BrainCall("c1", "calendar_read", JsonObject(mapOf("day" to kotlinx.serialization.json.JsonPrimitive("yarın"))), write = false)))
                    } else {
                        BrainSays("Yarın " + messages.last().jsonObject.getValue("text").jsonPrimitive.content)
                    }
                }
            b.create("a")
            b.say("a", "m1", "Yarın ne var?")
            assertEquals("completed", until("a", "turn/ended").word("reason"))
            assertEquals(listOf("calendar_read yarın"), asked)
            assertEquals("Yarın 2 iş var", until("a", "message/completed", 2).word("text"))
        }

    /** One that is still closing while the next one starts is ordinary; each must keep to its own thread and its own files. */
    @Test fun `two brains at once do not get into each other's way`() =
        runBlocking {
            val both =
                listOf("eski", "yeni").map { name ->
                    val b =
                        brain(tmp.newFolder(name)) { _, _, messages, _ ->
                            if (messages.size < 2 * ROUNDS) BrainSays("", listOf(BrainCall("c${messages.size}", "read", none, write = false))) else BrainSays(name)
                        }
                    b.create(name)
                    name to b
                }
            both.forEach { (name, b) -> b.say(name, "m1", "oku") }
            both.forEach { (name, _) ->
                assertEquals("completed", until(name, "turn/ended").word("reason"))
                assertEquals(name, seen.last { it.session == name && it.type == "message/completed" }.word("text"))
                assertEquals(listOf("$name.jsonl"), File(tmp.root, name).list().orEmpty().toList())
            }
        }

    @Test fun `stopping everything ends a waiting model and a running tool`() =
        runBlocking {
            val stopped = AtomicInteger()
            val b =
                brain(tmp.root, tools = { _, _, _ -> hang(stopped) }) { s, _, _, _ ->
                    if (s == "model") hang(stopped)
                    BrainSays("", listOf(BrainCall("c", "shell", none, write = true)))
                }
            b.create("model")
            b.create("tool")
            b.say("model", "m", "x")
            b.say("tool", "m", "x")
            until("tool", "call/started")
            b.stopAll()
            assertEquals("cancelled", until("model", "turn/ended").word("reason"))
            assertEquals("UNKNOWN", until("tool", "call/ended").word("effect"))
            withTimeout(2_000) { while (stopped.get() < 2) delay(5) }
        }

    private suspend fun hang(stopped: AtomicInteger): Nothing =
        try {
            awaitCancellation()
        } finally {
            stopped.incrementAndGet()
        }

    @Test fun `a model that fails says why and the chat goes on`() =
        runBlocking {
            val first = AtomicInteger()
            val b = brain(tmp.root) { _, _, _, _ -> if (first.getAndIncrement() == 0) error("kota doldu") else BrainSays("tamam") }
            b.create("a")
            b.say("a", "m1", "x")
            assertEquals("kota doldu", until("a", "turn/ended").word("message"))
            b.say("a", "m2", "x")
            assertEquals("completed", until("a", "turn/ended", 2).word("reason"))
        }

    @Test fun `a brain that dies is started again from its record`() =
        runBlocking {
            val cores = AtomicInteger()
            var kill: (() -> Unit)? = null
            val b =
                brain(
                    tmp.root,
                    core = { onLine ->
                        val real = BrainNative(tmp.root, onLine)
                        if (cores.getAndIncrement() == 0) kill = real::close
                        real
                    },
                ) { _, _, m, _ -> if (m.size == 1) awaitCancellation() else BrainSays("tamam") }
            b.create("a")
            b.say("a", "m1", "yarım kalan")
            until("a", "turn/started")
            kill!!()
            assertEquals("interrupted", until("a", "turn/ended").word("reason"))
            assertEquals(1, b.restarts)
            b.say("a", "m2", "sürdür")
            assertEquals("completed", until("a", "turn/ended", 2).word("reason"))
        }

    @Test fun `no name leads out of the brain's own folder`() =
        runBlocking {
            val b = brain(tmp.root) { _, _, _, _ -> BrainSays("") }
            listOf("../x", "a/b", "", "a".repeat(81)).forEach {
                try {
                    b.create(it)
                    fail(it)
                } catch (_: IllegalArgumentException) {
                    // Refused before the brain hears of it.
                }
            }
            assertFalse(File(tmp.root.parentFile, "x.jsonl").exists())
            assertTrue(tmp.root.listFiles().orEmpty().isEmpty())
        }

    private companion object {
        const val ROUNDS = 20
    }
}
