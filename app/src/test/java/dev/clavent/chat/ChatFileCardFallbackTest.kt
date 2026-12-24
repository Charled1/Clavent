package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Device report 2026-12-13: the model hand-built an XLSX with bash instead of doc_create, so
 * no MEDIA_FILE_TOOLS result carried a file and the reply showed no tappable card. The turn-end
 * promotion falls back to the /sdcard path named in the final reply when that file exists.
 */
class ChatFileCardFallbackTest {
    private fun user(key: String = "u1") = ChatItem.User(key, "create an Excel file")

    private fun assistant(
        key: String = "a1",
        text: String,
    ) = ChatItem.Assistant(key, text)

    private fun tool(
        key: String = "t1",
        name: String,
        filePath: String? = null,
        fileMime: String? = null,
        image: Pair<String, String>? = null,
    ) = ChatItem.Tool(key, name, "summary", result = "done", image = image, filePath = filePath, fileMime = fileMime)

    private fun lastAssistant(items: List<ChatItem>) = items.last { it is ChatItem.Assistant } as ChatItem.Assistant

    @Test
    fun replyMentioningExistingXlsxGetsTheCard() {
        val items =
            listOf(
                user(),
                tool(name = "bash"),
                assistant(text = "Oluşturdum: /sdcard/Download/meyveler.xlsx"),
            )
        val promoted = promoteLastToolMediaToReply(items) { it == "/sdcard/Download/meyveler.xlsx" }
        val reply = lastAssistant(promoted)
        assertEquals("/sdcard/Download/meyveler.xlsx", reply.filePath)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            reply.fileMime,
        )
    }

    @Test
    fun missingFileGetsNoCard() {
        val items =
            listOf(
                user(),
                tool(name = "bash"),
                assistant(text = "Oluşturdum: /sdcard/Download/meyveler.xlsx"),
            )
        val promoted = promoteLastToolMediaToReply(items) { false }
        assertNull(lastAssistant(promoted).filePath)
        assertNull(lastAssistant(promoted).fileMime)
    }

    @Test
    fun nonSdcardPathGetsNoCard() {
        val items =
            listOf(
                user(),
                tool(name = "bash"),
                assistant(text = "Oluşturdum: /data/local/tmp/meyveler.xlsx"),
            )
        // Even an existence check that would say yes must not attach a non-/sdcard path:
        // toolFileFromText only extracts /sdcard/… paths with a known MIME.
        val promoted = promoteLastToolMediaToReply(items) { true }
        assertNull(lastAssistant(promoted).filePath)
        assertNull(lastAssistant(promoted).fileMime)
    }

    @Test
    fun mediaToolFileWinsOverReplyText() {
        val items =
            listOf(
                user(),
                tool(
                    name = "doc_create",
                    filePath = "/sdcard/Download/Orion/rapor.xlsx",
                    fileMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                ),
                assistant(text = "Bitti: /sdcard/Download/Orion/baska.xlsx"),
            )
        val promoted = promoteLastToolMediaToReply(items) { true }
        val reply = lastAssistant(promoted)
        assertEquals("/sdcard/Download/Orion/rapor.xlsx", reply.filePath)
        assertEquals(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            reply.fileMime,
        )
    }

    @Test
    fun mediaToolImageWinsOverReplyText() {
        val items =
            listOf(
                user(),
                tool(name = "image_chart", image = "image/png" to "abc"),
                assistant(text = "Bitti: /sdcard/Download/Orion/baska.xlsx"),
            )
        val promoted = promoteLastToolMediaToReply(items) { true }
        val reply = lastAssistant(promoted)
        assertEquals("image/png" to "abc", reply.image)
        assertNull(reply.filePath)
    }

    @Test
    fun earlierTurnIsLeftAlone() {
        val items =
            listOf(
                user("u1"),
                assistant("a1", "Eski: /sdcard/Download/Orion/eski.xlsx"),
                user("u2"),
                assistant("a2", "Yeni cevap, dosya yok."),
            )
        val promoted = promoteLastToolMediaToReply(items) { true }
        val earlier = items.first { it.key == "a1" } as ChatItem.Assistant
        val earlierAfter = promoted.first { it.key == "a1" } as ChatItem.Assistant
        assertEquals(earlier, earlierAfter)
        assertNull(lastAssistant(promoted).filePath)
    }
}
