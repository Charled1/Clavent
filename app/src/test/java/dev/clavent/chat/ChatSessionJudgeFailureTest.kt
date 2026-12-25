package dev.clavent.chat

import dev.clavent.decision.DecisionHub
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.EngineUpdate
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/**
 * A decision model that fails before the turn starts must not leave the chat busy forever: the send
 * falls back to an unjudged turn (which then parks on the dead engine), so `anyBusy` always clears.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ChatSessionJudgeFailureTest {
    private class DownEngine : DshEngine {
        val clientCalls = AtomicInteger(0)

        override suspend fun client(): DshClient {
            clientCalls.incrementAndGet()
            error("the engine is down")
        }

        override fun stop() = Unit

        override val current: DshClient? = null

        override val alive: StateFlow<Boolean> = MutableStateFlow(false)

        override val updates: SharedFlow<EngineUpdate> = MutableSharedFlow()
    }

    @Test fun `a throwing judge still ends the turn and clears busy`() {
        val context = RuntimeEnvironment.getApplication()
        val hub =
            DecisionHub(
                config = { throw IllegalStateException("config boom") },
                decider = { null },
            )
        val chat = ChatSession(context, speakEnabled = { false }, dshEngine = DownEngine(), decisions = hub)

        chat.send("hello")

        val deadline = System.currentTimeMillis() + 15_000
        while ((chat.anyBusy.value || chat.interruptedTurn.value == null) && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        assertFalse("anyBusy stays true after the judge failed", chat.anyBusy.value)
        assertNotNull(chat.interruptedTurn.value)
    }
}
