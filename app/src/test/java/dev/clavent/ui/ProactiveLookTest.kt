package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-11-30 (screenshot): Proactive cards touched the screen edges, showed raw ** marks and three same-looking text buttons. */
class ProactiveLookTest {
    private val src =
        File("src/main/java/dev/clavent/ui/ProactiveScreen.kt").readText() +
            File("src/main/java/dev/clavent/ui/ProactiveCards.kt").readText()

    @Test fun `cards sit inside the page margin`() {
        assertTrue("contentPadding" in src && "Space.page" in src)
    }

    @Test fun `card body is rendered markdown, not raw marks`() {
        assertTrue("Markdown.inline(" in src)
    }

    /** Stitch 28: one wide primary pill, a quiet skip pill, and mute kept in the overflow menu. */
    @Test fun `open in chat is the one primary pill and skip dismisses`() {
        assertTrue("CpButton(" in src)
        assertTrue("PR.string.proactive_open_chat" in src)
        assertTrue("PR.string.proactive_skip" in src)
        assertTrue("actions.onDismiss(card)" in src)
        assertFalse("TextButton(onClick = onDismiss)" in src)
        assertFalse("\"○ \"" in src)
    }

    @Test fun `switching on still goes through the consent sheet`() {
        assertTrue("ProactiveConsentSheet(app, turningOn = true)" in src)
    }

    @Test fun `relative labels bucket by age`() {
        val now = 1_000_000_000_000L
        assertEquals(ProactiveRelativeKind.JUST_NOW, proactiveRelative(now - 30_000L, now).kind)
        assertEquals(ProactiveRelativeKind.JUST_NOW, proactiveRelative(now + 5_000L, now).kind)
        val minutes = proactiveRelative(now - 14 * 60_000L, now)
        assertEquals(ProactiveRelativeKind.MINUTES, minutes.kind)
        assertEquals(14, minutes.amount)
        val hours = proactiveRelative(now - 3 * 3_600_000L, now)
        assertEquals(ProactiveRelativeKind.HOURS, hours.kind)
        assertEquals(3, hours.amount)
        assertEquals(ProactiveRelativeKind.OLDER, proactiveRelative(now - 2 * 86_400_000L, now).kind)
    }

    @Test fun `each card says where it came from`() {
        assertEquals(ProactiveTopic.BUDGET, ProactiveTopic.of("month_saving", task = false))
        assertEquals(ProactiveTopic.MESSAGES, ProactiveTopic.of("missed_call", task = false))
        assertEquals(ProactiveTopic.CAMPAIGN, ProactiveTopic.of("campaign", task = false))
        assertEquals(ProactiveTopic.TASK, ProactiveTopic.of("Gündem", task = true))
    }
}
