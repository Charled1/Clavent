package dev.clavent.chat

import android.content.Context
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** ADR-0122: an ordinary chat never turns into the personal agent, and the personal agent is one chat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class PersonalAgentTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun chat() = ChatSession(context, speakEnabled = { false }, dshEngine = null)

    @Test fun theLastChatIsNotTakenForThePersonalAgent() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().putString("session", "an-old-chat").commit()
        val chat = chat()
        assertNull(chat.mainSession)
        assertEquals("an-old-chat", chat.currentSession())
        assertFalse(chat.isPersonal(chat.current.value))
    }

    @Test fun aNewChatIsOrdinaryAndTheAgentIsTheSameChatEachTime() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        val chat = chat()
        chat.newChat(prewarm = false)
        assertFalse(chat.isPersonal(chat.current.value))
        chat.openMain(prewarm = false)
        val agent = chat.current.value
        assertTrue(chat.isPersonal(agent))
        chat.openMain(prewarm = false)
        assertSame(agent, chat.current.value)
        chat.newChat(prewarm = false)
        assertFalse(chat.isPersonal(chat.current.value))
    }

    @Test fun theStoredAgentOpensFromAnyChat() {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().putString("main-thread", "agent").putString("session", "other").commit()
        val chat = chat()
        assertFalse(chat.isPersonal(chat.current.value))
        chat.openMain(prewarm = false)
        assertEquals("agent", chat.currentSession())
        assertTrue(chat.isPersonal(chat.current.value))
    }

    private companion object {
        const val PREFS = "chat"
    }
}
