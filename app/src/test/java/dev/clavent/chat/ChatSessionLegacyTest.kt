package dev.clavent.chat

import dev.clavent.R
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.EngineUpdate
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * A2: chats run only on the embedded dsh engine. A session made by a removed engine (no dsh log for it)
 * must open read-only: opening, prewarming and sending it start no engine process and no turn; the send
 * is refused with the legacy notice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ChatSessionLegacyTest {
    private class CountingEngine : DshEngine {
        val clientCalls = AtomicInteger(0)

        override suspend fun client(): DshClient {
            clientCalls.incrementAndGet()
            error("the engine must not start for a legacy chat")
        }

        override fun stop() = Unit

        override val current: DshClient? = null

        override val alive: StateFlow<Boolean> = MutableStateFlow(false)

        override val updates: SharedFlow<EngineUpdate> = MutableSharedFlow()
    }

    private fun assertLegacySessionRefused(id: String) {
        val context = RuntimeEnvironment.getApplication()
        val engine = CountingEngine()
        val chat = ChatSession(context, speakEnabled = { false }, dshEngine = engine)

        chat.open(id)
        val run = chat.current.value
        // open() also launches the transcript load; run it synchronously here so the assert is deterministic.
        run.loadTranscript(id)
        chat.warmUp()
        chat.send("merhaba")

        assertEquals(id, chat.currentSession())
        assertFalse(run.isDsh)
        assertTrue(run.isLegacy)
        assertFalse(chat.busy.value)
        assertEquals(0, engine.clientCalls.get())
        val notice = run.items.value.single() as ChatItem.Notice
        assertTrue(notice.isError)
        assertEquals(context.getString(R.string.legacy_engine_disabled), notice.text)
    }

    @Test fun legacyOpenCodeSessionStartsNothing() = assertLegacySessionRefused("ses_e14e0266bffe9kCbOZN1ypBLU0")

    @Test fun legacyClaudeSessionStartsNothing() = assertLegacySessionRefused("3f8a2c1e-0000-4000-8000-000000000001")
}
