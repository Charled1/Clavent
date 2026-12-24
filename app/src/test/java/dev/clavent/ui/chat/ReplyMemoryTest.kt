package dev.clavent.ui.chat

import dev.clavent.chat.ChatItem
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryRecall
import dev.clavent.memory.UserMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyMemoryTest {
    private val memory = UserMemory("a", MemoryKind.FACT, "home is Ankara", 1, 1)
    private val context = MemoryRecall.formatRecall(listOf(memory))
    private val turn =
        listOf(
            ChatItem.User("u", "/plan " + context + "\n\nwhere?"),
            ChatItem.Tool("t", "context", context),
            ChatItem.Assistant("progress", "checking", interim = true),
            ChatItem.Assistant("answer", "Ankara"),
            ChatItem.User("next", "hello"),
            ChatItem.Assistant("other", "hi"),
        )

    @Test fun memoryAndScreenContextDoNotLeakIntoTheJobTitle() {
        val screen = dev.clavent.ui.screenContextPrefix("Maps")
        val request = "/plan " + context + "\n\n" + screen + "where?"
        assertEquals("/plan where?", dev.clavent.chat.displayPrompt(request))
    }

    @Test fun retriesPeelNestedRecallAndKeepTheOriginalMultilineRequest() {
        val screen = dev.clavent.ui.screenContextPrefix("Maps")
        val request = "https://example.org/\n\ncompare these"
        val wrapped = (context + "\n\n").repeat(3) + screen + request
        assertEquals(request, displayText(wrapped) { it })
        assertEquals(screen + request, dev.clavent.chat.retryPrompt(wrapped))
        assertEquals("/plan $request", dev.clavent.chat.displayPrompt("/plan $wrapped"))
        assertEquals(request, dev.clavent.chat.displayPrompt(screen + wrapped))
        assertEquals("", dev.clavent.chat.retryPrompt(context))
        assertEquals("quote\n$context", dev.clavent.chat.displayPrompt("quote\n$context"))
    }

    @Test fun onlyTheAnswerForThatTurnLinksToCurrentMatchingEntries() {
        assertEquals(mapOf("answer" to listOf(memory)), replyMemories(turn, listOf(memory)))
        assertTrue(replyMemories(turn, listOf(memory.copy(text = "changed"))).isEmpty())
        assertTrue(replyMemories(turn, emptyList()).isEmpty())
    }

    @Test fun blocksFromBeforeTheDatesStillMatchAndAlwaysOnMemoriesDoNotMarkEveryReply() {
        val old = MemoryRecall.HEADER + "\n- home is Ankara"
        val oldTurn = listOf(ChatItem.User("u", old + "\n\nwhere?"), ChatItem.Assistant("answer", "Ankara"))
        assertEquals(mapOf("answer" to listOf(memory)), replyMemories(oldTurn, listOf(memory)))
        assertTrue(replyMemories(turn, listOf(memory.copy(always = true))).isEmpty())
    }

    @Test fun contextStepIsHiddenWithoutChangingTheTranscriptOrAnOrdinaryTool() {
        val visible = visibleChatItems(turn + ChatItem.Tool("read", "memory_list", "query"))
        assertEquals(listOf("u", "progress", "answer", "next", "other", "read"), visible.map { it.key })
        assertEquals(context, (turn[1] as ChatItem.Tool).summary)
        assertEquals("/plan where?", dev.clavent.chat.displayPrompt((turn.first() as ChatItem.User).text))
    }
}
