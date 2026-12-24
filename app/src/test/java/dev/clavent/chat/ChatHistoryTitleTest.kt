package dev.clavent.chat

import dev.clavent.memory.DailyDigest
import dev.clavent.memory.MemoryRecall
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChatHistoryTitleTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun appendUser(
        dsh: DshHistory,
        id: String,
        text: String,
        seq: Long = 1,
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
                        put("content", text)
                    },
                )
            },
        )
    }

    private fun history(
        id: String,
        firstText: String,
    ): ChatHistory {
        val dsh = DshHistory(File(tmp.root, "dsh-log"))
        appendUser(dsh, id, firstText)
        return ChatHistory(File(tmp.root, "meta.properties"), dsh)
    }

    @Test fun legacy_digest_prompt_hidden() = assertTrue(history("s1", DailyDigest.PROMPT_PREFIX + " 2026-11-14 günü …").list().isEmpty())

    @Test fun recalled_memories_stay_out_of_the_title() {
        val recalled = MemoryRecall.HEADER + "\n- likes tea (2026-12-01)\n\n"
        assertEquals("hava nasıl", history("m1", recalled + "hava nasıl").list().single().title)
        val withContext = history("m2", "[Bağlam: proje]\n" + recalled + "hava nasıl").list()
        assertEquals("hava nasıl", withContext.first { it.id == "m2" }.title)
    }

    @Test fun background_run_hidden() =
        assertTrue(
            history("b1", ChatHistory.BACKGROUND_PREAMBLE + "\nSen kullanıcının telefonundaki kişisel asistansın.").list().isEmpty(),
        )

    @Test fun named_background_run_visible() {
        val h = history("b2", ChatHistory.BACKGROUND_PREAMBLE + "\nözet")
        h.rename("b2", "Günlük özet — 14 Kasım")
        val e = h.list().single()
        assertEquals("Günlük özet — 14 Kasım", e.title)
        assertFalse(e.system)
    }

    @Test fun blank_first_text_still_system() {
        val e = history("s2", "   ").list().single()
        assertTrue(e.system)
    }

    @Test fun named_session_wins() {
        val h = history("s3", DailyDigest.PROMPT_PREFIX + " x")
        h.rename("s3", "Günlük özet — 14 Kasım")
        val e = h.list().single()
        assertEquals("Günlük özet — 14 Kasım", e.title)
        assertFalse(e.system)
    }

    @Test fun ordinary_chat_keeps_first_text() {
        val e = history("s4", "Hava nasıl?").list().single()
        assertEquals("Hava nasıl?", e.title)
        assertFalse(e.system)
    }

    @Test fun background_run_hidden_with_bracket_line_in_body() =
        assertTrue(history("b3", ChatHistory.BACKGROUND_PREAMBLE + "\nNotlar:\n[10:02] Chrome [1]\nmetin").list().isEmpty())

    @Test fun listing_partitions_archived_from_a_single_scan() {
        val dshDir = File(tmp.root, "dsh-log")
        val dsh = DshHistory(dshDir)

        fun chat(
            id: String,
            text: String,
        ) = appendUser(dsh, id, text)

        chat("keep", "Keep me")
        chat("idle", "Idle chat")
        File(dshDir, "idle.jsonl").setLastModified(System.currentTimeMillis() - 40 * 86_400_000L)

        val h = ChatHistory(File(tmp.root, "meta-dsh.properties"), dsh = dsh)
        val fresh = h.listing()
        assertEquals(setOf("keep", "idle"), fresh.first.map { it.id }.toSet())
        assertTrue(fresh.second.isEmpty())

        assertEquals(1, h.archiveIdle(30, keep = setOf("keep")))
        val archived = h.listing()
        assertEquals(listOf("keep"), archived.first.map { it.id })
        assertEquals(listOf("idle"), archived.second.map { it.id })
    }

    @Test fun user_text_like_legacy_prefix_visible() =
        assertEquals(
            "Aşağıda kullanıcının yorumları var, özetle",
            history("u1", "Aşağıda kullanıcının yorumları var, özetle").list().single().title,
        )
}
