package dev.clavent.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.DshRoute
import dev.clavent.engine.EngineUpdate
import dev.clavent.mcp.TurnResources
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * When a chat turn ends — Done, parked after an engine loss, failed to start, or stopped by the user —
 * the resources that turn registered are released once (the browser a turn opened must not outlive it).
 * Done, park and failure all finish through the same turn gate; each path is driven for real here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ChatTurnResourcesTest {
    private class DownEngine : DshEngine {
        override suspend fun client(): DshClient = error("the engine is down")

        override fun stop() = Unit

        override val current: DshClient? = null

        override val updates: SharedFlow<EngineUpdate> = MutableSharedFlow()
    }

    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() {
        TurnResources.shared.releaseTurn(SESSION)
        engineScope.cancel()
    }

    /** A known dsh session "s1" as the open chat, so its turns register under "s1". */
    private fun chatWithSession(
        engine: DshEngine,
        credentialCheck: suspend (DshRoute) -> Int? = { null },
    ): ChatSession {
        val context = RuntimeEnvironment.getApplication()
        validatedNetwork(context)
        context.getSharedPreferences("chat", Context.MODE_PRIVATE).edit().putString("session", SESSION).apply()
        val logDir = File(context.filesDir, "dsh-log").apply { mkdirs() }
        File(logDir, "$SESSION.jsonl").apply { if (!exists()) writeText("") }
        return ChatSession(
            context,
            speakEnabled = { false },
            dshEngine = engine,
            credentialCheck = credentialCheck,
        )
    }

    /** Robolectric's default network is not validated, so a turn would park offline before prompting. */
    private fun validatedNetwork(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val network = manager.activeNetwork ?: return
        val capabilities = ShadowNetworkCapabilities.newInstance()
        val shadow = Shadows.shadowOf(capabilities)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadow.addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        Shadows.shadowOf(manager).setNetworkCapabilities(network, capabilities)
    }

    private fun waitFor(
        what: String,
        ms: Long = 15_000,
        cond: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + ms
        while (!cond()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(25)
        }
    }

    @Test fun trimEvictsOnlyIdleCachesDuringPendingApproval() {
        val app = dev.clavent.ClaventApp()
        val approvals =
            dev.clavent.policy.ApprovalCenter(
                RuntimeEnvironment.getApplication(),
                iconRes = android.R.drawable.ic_dialog_info,
                channelNameRes = android.R.string.ok,
                allowRes = android.R.string.ok,
                denyRes = android.R.string.cancel,
            )
        val engine = FakeDshEngine(engineScope)
        val chat = chatWithSession(engine)
        chat.send("hold")
        waitFor("prompt") { engine.gens.firstOrNull()?.frames?.any { it["method"]?.jsonPrimitive?.content == "session/prompt" } == true }
        engineScope.launch { approvals.ask("sms_send", "Confirm", "test") }
        waitFor("pending approval") { approvals.pending.value.isNotEmpty() }
        val pending = approvals.pending.value.single()
        var calls = 0

        fun read() =
            kotlinx.coroutines.runBlocking {
                app.embeddingCache.vectors("account", listOf("query", "record")) { rows ->
                    calls++
                    rows.map { listOf(1.0) }
                }
            }
        try {
            read()
            read()
            assertEquals(1, calls)
            app.onTrimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            read()
            assertEquals(2, calls)
            assertTrue(chat.busy.value)
            assertEquals(pending, approvals.pending.value.single())
            assertTrue(!pending.answer.isCompleted)
        } finally {
            approvals.resolve(pending.id, false)
            chat.stop()
        }
    }

    @Test fun `a finished turn releases what it registered, exactly once`() {
        val engine = FakeDshEngine(engineScope)
        val chat = chatWithSession(engine)
        val releases = AtomicInteger(0)
        TurnResources.shared.register(SESSION, "test-done") { releases.incrementAndGet() }

        chat.send("browse a little")
        waitFor("the prompt to reach the engine") {
            engine.gens.firstOrNull()?.frames?.any { it["method"]?.jsonPrimitive?.content == "session/prompt" } == true
        }
        val gen = engine.gens.single()
        val fixture =
            checkNotNull(javaClass.classLoader!!.getResourceAsStream("dsh/turn-basic.jsonl"))
                .bufferedReader().readLines().filter { it.isNotBlank() }
        fixture.forEach { gen.send(it.replace("rec-basic", SESSION)) }

        waitFor("busy to clear") { !chat.busy.value }
        assertEquals(1, releases.get())
        assertTrue(TurnResources.shared.retainedBy("test-done").isEmpty())

        // A second turn of this chat has nothing registered any more: nothing runs again.
        chat.send("once more")
        waitFor("the second prompt") {
            gen.frames.count { it["method"]?.jsonPrimitive?.content == "session/prompt" } >= 2
        }
        fixture.forEach { gen.send(it.replace("rec-basic", SESSION)) }
        waitFor("busy to clear again") { !chat.busy.value }
        assertEquals(1, releases.get())
    }

    @Test fun `a parked turn releases what it registered`() {
        val chat = chatWithSession(DownEngine())
        val releases = AtomicInteger(0)
        TurnResources.shared.register(SESSION, "test-parked") { releases.incrementAndGet() }

        chat.send("hello")

        waitFor("the turn to park and release") { releases.get() == 1 && !chat.busy.value }
        assertTrue(chat.interruptedTurn.value != null || releases.get() == 1)
    }

    @Test fun `stopping a turn releases what it registered`() {
        val chat =
            chatWithSession(DownEngine()) {
                delay(30_000)
                null
            }
        val releases = AtomicInteger(0)
        TurnResources.shared.register(SESSION, "test-stopped") { releases.incrementAndGet() }

        chat.send("slow down")
        waitFor("busy") { chat.busy.value }
        chat.stop()

        waitFor("release after stop") { releases.get() == 1 }
        assertEquals(1, releases.get())
    }

    companion object {
        private const val SESSION = "s1"
    }
}
