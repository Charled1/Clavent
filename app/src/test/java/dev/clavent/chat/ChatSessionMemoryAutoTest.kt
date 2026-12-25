package dev.clavent.chat

import dev.clavent.R
import dev.clavent.engine.DshClient
import dev.clavent.engine.DshEngine
import dev.clavent.engine.EngineUpdate
import dev.clavent.memory.MemoryAuto
import dev.clavent.memory.MemoryCandidate
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.MemoryRecall
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemoryStore
import dev.clavent.memory.encodeSuggestionArg
import dev.clavent.settings.ProviderSecrets
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.chat.displayText
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Öğrenen hafıza wiring in the chat: a matching send recalls (and stamps) the memory, and
 * Kaydet/Yoksay on a suggestion notice saves (merge-aware, through the store) or just clears it.
 * The engine is down on purpose: recall happens before the send, resolution needs no engine.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
)
class ChatSessionMemoryAutoTest {
    private class FakeSecrets : ProviderSecrets {
        val values = mutableMapOf<String, String>()

        override fun get(name: String) = values[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) values.remove(name) else values[name] = value
        }

        override fun has(name: String) = values.containsKey(name)
    }

    private class DownEngine : DshEngine {
        override suspend fun client(): DshClient = error("the engine is down")

        override fun stop() = Unit

        override val current: DshClient? = null

        override val alive: StateFlow<Boolean> = MutableStateFlow(false)

        override val updates: SharedFlow<EngineUpdate> = MutableSharedFlow()
    }

    private fun storeWithTea(): UserMemoryStore {
        var tick = 1_000_000L
        val store = UserMemoryStore(FakeSecrets()) { tick++ }
        val result = store.save(MemoryKind.PREFERENCE, "Prefers tea at breakfast", provenance = MemoryProvenance.MODEL)
        assertTrue("expected save to succeed, got $result", result is MemorySaveResult.Saved)
        return store
    }

    private fun chatWith(store: UserMemoryStore): ChatSession =
        ChatSession(
            RuntimeEnvironment.getApplication(),
            speakEnabled = { false },
            dshEngine = DownEngine(),
        ).also { it.memoryAuto = MemoryAuto(store, complete = { null }) }

    private fun awaitGone(
        chat: ChatSession,
        key: String,
    ) {
        val deadline = System.currentTimeMillis() + 10_000
        while (chat.items.value.any { it.key == key } && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertTrue("suggestion notice never cleared", chat.items.value.none { it.key == key })
    }

    private fun awaitNotice(
        chat: ChatSession,
        text: String,
    ): ChatItem.Notice {
        val deadline = System.currentTimeMillis() + 10_000
        var notice = chat.items.value.filterIsInstance<ChatItem.Notice>().lastOrNull { it.text == text }
        while (notice == null && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
            notice = chat.items.value.filterIsInstance<ChatItem.Notice>().lastOrNull { it.text == text }
        }
        assertTrue("suggestion notice never appeared", notice != null)
        return checkNotNull(notice)
    }

    @Test fun `sending a matching message recalls and stamps the memory`() {
        val store = storeWithTea()
        val chat = chatWith(store)

        chat.send("is tea served at breakfast today?")

        // The open run's own list: chat.items mirrors it through a coroutine and may lag under load.
        val prompt = chat.current.value.items.value.filterIsInstance<ChatItem.User>().single().text
        assertTrue(prompt.contains(MemoryRecall.HEADER))
        assertEquals("is tea served at breakfast today?", displayText(prompt) { it })
        assertTrue("the matching memory must be stamped recalled", store.all().single().lastRecalledAt > 0)
    }

    @Test fun `save stores the candidate and clears the suggestion, ignore only clears`() {
        val store = storeWithTea()
        val chat = chatWith(store)
        val run = chat.current.value

        run.notice(
            "Öğrendim: Lives in Istanbul",
            isError = false,
            action = null,
            actionArg = encodeSuggestionArg(MemoryCandidate(MemoryKind.FACT, "Lives in Istanbul")),
        )
        val saved = awaitNotice(chat, "Öğrendim: Lives in Istanbul")

        chat.resolveLearned(saved.key, save = true)

        assertTrue(store.all().any { it.text == "Lives in Istanbul" })
        awaitGone(chat, saved.key)

        run.notice(
            "Öğrendim: Runs daily",
            isError = false,
            action = null,
            actionArg = encodeSuggestionArg(MemoryCandidate(MemoryKind.FACT, "Runs daily")),
        )
        val ignored = awaitNotice(chat, "Öğrendim: Runs daily")

        chat.resolveLearned(ignored.key, save = false)

        assertTrue(store.all().none { it.text == "Runs daily" })
        awaitGone(chat, ignored.key)
    }

    @Test fun `a contradiction shows both texts and can be updated or kept beside`() {
        val store = storeWithTea()
        val chat = chatWith(store)
        val old = store.all().single()
        val change =
            MemoryCandidate(
                MemoryKind.PREFERENCE,
                "Prefers coffee at breakfast",
                replacesId = old.id,
                replacesText = old.text,
            )

        chat.addLearnedSuggestion(change)
        val context = RuntimeEnvironment.getApplication()
        val text = context.getString(R.string.learned_change, old.text, change.text)
        chat.resolveLearned(awaitNotice(chat, text).key, save = true, beside = true)
        assertEquals(2, store.all().size)

        store.delete(store.all().first { it.id != old.id }.id)
        chat.addLearnedSuggestion(change)
        Thread.sleep(200)
        chat.resolveLearned(awaitNotice(chat, text).key, save = true)
        assertEquals("Prefers coffee at breakfast", store.all().single().text)
        assertEquals("Prefers tea at breakfast", store.all().single().previous)
    }
}
