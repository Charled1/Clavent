package dev.clavent.ui

import dev.clavent.chat.ChatHistory
import dev.clavent.chat.DrawerRow
import dev.clavent.sourceText
import dev.clavent.ui.chat.ChatDay
import dev.clavent.ui.chat.dayHeads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset

/** ADR-0122: one home page; every chat leads back to it. */
class OneHomeTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `the app opens on the home page`() {
        val main = src("MainActivity.kt")
        assertTrue("app.chat.goHome(" in main)
        // Every page asks in the one chat; a chat beside it is only ever the user's own wish.
        assertFalse("newChat(" in main.replace("req.newChat", ""))
    }

    @Test fun `back goes from the map to the day and from a chat home`() {
        val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        assertTrue("if (showWelcome) day = true else app.chat.goHome()" in chat)
        assertEquals("only the user's own command opens a chat beside it", 1, Regex("app\\.chat\\.newChat\\(").findAll(chat).count())
    }

    @Test fun `the goals tile follows its setting`() {
        assertTrue("if (goalsMenu) DrawerPlace(CpIcons.ListChecks" in src("ui/chat/ChatDrawer.kt"))
    }

    @Test fun `chats stand under their day once`() {
        val now = LocalDateTime.of(2026, 12, 25, 10, 0)

        fun row(
            id: String,
            at: LocalDateTime,
            pinned: Boolean = false,
            inGroup: Boolean = false,
        ) = DrawerRow.Chat(ChatHistory.Entry(id, id, at.toInstant(ZoneOffset.UTC).toEpochMilli(), pinned), inGroup)
        val rows =
            listOf(
                row("p", now.minusDays(40), pinned = true),
                row("a", now.minusHours(1)),
                row("old run", now.minusDays(9), inGroup = true),
                row("b", now.minusHours(2)),
                row("c", now.minusDays(1)),
                row("d", now.minusDays(4)),
                row("e", now.minusDays(20)),
            )
        val heads = dayHeads(rows, now.toInstant(ZoneOffset.UTC).toEpochMilli(), ZoneOffset.UTC)
        assertEquals(listOf(ChatDay.PINNED, ChatDay.TODAY, ChatDay.YESTERDAY, ChatDay.WEEK, ChatDay.OLDER), rows.mapNotNull { heads[it] })
        assertEquals(null, heads[rows[2]])
    }
}
