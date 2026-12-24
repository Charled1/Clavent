package dev.clavent.chat

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Tasarım 5 · Ayarlar: chats nobody touched for 30 days move to the archive; new activity brings them back. */
class ChatArchiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = 86_400_000L
    private val now = 100 * day

    private lateinit var dsh: DshHistory
    private lateinit var dshDir: File

    private fun history(vararg chats: Pair<String, Long>): ChatHistory {
        dshDir = File(tmp.root, "dsh-log")
        dsh = DshHistory(dshDir)
        chats.forEachIndexed { i, (id, modified) -> write(id, modified, seq = (i + 1).toLong()) }
        return ChatHistory(File(tmp.root, "meta.properties"), dsh)
    }

    private fun write(
        id: String,
        modified: Long,
        seq: Long = 99,
    ) {
        dsh.append(
            id,
            buildJsonObject {
                put("type", "user/message")
                put("seq", seq)
                put(
                    "data",
                    buildJsonObject {
                        put("id", "m-$id")
                        putJsonObject("source") { put("kind", "user") }
                        put("content", "sohbet $id")
                    },
                )
            },
        )
        File(dshDir, "$id.jsonl").setLastModified(modified)
    }

    @Test fun idle_chats_move_to_the_archive() {
        val h = history("old" to now - 40 * day, "new" to now - 2 * day)
        assertEquals(1, h.archiveIdle(days = 30, keep = emptySet(), now = now))
        assertEquals(listOf("new"), h.list().map { it.id })
        assertEquals(listOf("old"), h.archived().map { it.id })
    }

    @Test fun pinned_and_open_chats_stay() {
        val h = history("pin" to now - 40 * day, "open" to now - 40 * day)
        h.setPinned("pin", true)
        assertEquals(0, h.archiveIdle(days = 30, keep = setOf("open"), now = now))
        assertTrue(h.archived().isEmpty())
    }

    @Test fun new_activity_brings_a_chat_back() {
        val h = history("old" to now - 40 * day)
        h.archiveIdle(days = 30, keep = emptySet(), now = now)
        write("old", now)
        assertEquals(listOf("old"), h.list().map { it.id })
        assertTrue(h.archived().isEmpty())
    }

    @Test fun a_chat_can_be_taken_out_by_hand() {
        val h = history("old" to now - 40 * day)
        h.archiveIdle(days = 30, keep = emptySet(), now = now)
        h.unarchive("old")
        assertEquals(listOf("old"), h.list().map { it.id })
    }

    @Test fun a_chat_links_to_one_project_and_the_list_says_which() {
        val h = history("a" to now, "b" to now)
        h.setProject("a", "tatil")
        assertEquals("tatil", h.project("a"))
        assertEquals(mapOf("tatil" to 1), h.projectCounts())
        assertEquals("tatil", h.list().first { it.id == "a" }.project)
        h.setProject("a", null)
        assertEquals(null, h.project("a"))
        assertTrue(h.projectCounts().isEmpty())
    }

    @Test fun deleting_a_chat_drops_its_project_link() {
        val h = history("a" to now)
        h.setProject("a", "tatil")
        h.delete("a")
        assertTrue(h.projectCounts().isEmpty())
    }

    @Test fun removing_a_project_lets_its_chats_go() {
        val h = history("a" to now, "b" to now)
        h.setProject("a", "tatil")
        h.setProject("b", "kitap")
        h.dropProject("tatil")
        assertEquals(null, h.project("a"))
        assertEquals(mapOf("kitap" to 1), h.projectCounts())
    }
}
