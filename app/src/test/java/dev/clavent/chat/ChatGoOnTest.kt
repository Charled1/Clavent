package dev.clavent.chat

import android.content.Context
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ADR-0152: the app takes a waiting question up again; nobody typed that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ChatGoOnTest {
    private class DownEngine : dev.clavent.engine.DshEngine {
        override suspend fun client(): dev.clavent.engine.DshClient = error("no engine")

        override fun stop() = Unit

        override val current: dev.clavent.engine.DshClient? = null

        override val updates: SharedFlow<dev.clavent.engine.EngineUpdate> = MutableSharedFlow()
    }

    @Test fun `going on shows no message of the user's`() {
        val context: Context = RuntimeEnvironment.getApplication()
        val chat = ChatSession(context, speakEnabled = { false }, dshEngine = DownEngine())
        chat.goOn("Call it again.")
        assertTrue(chat.busy.value)
        assertEquals(0, chat.items.value.count { it is ChatItem.User })
    }
}
