package dev.clavent.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The 60 s clipboard clear: only the copied text goes, and only while it is still current. */
class SensitiveClipboardCopierTest {
    private val clipboard = FakeSensitiveClipboardPort()
    private val scheduler = FakeDelayedScheduler()
    private val copier = SensitiveClipboardCopier(clipboard, scheduler)

    private companion object {
        const val SIXTY_SECONDS_MS: Long = 60_000L
    }

    @Test fun `copy writes at once and schedules the clear at sixty seconds`() {
        copier.copy("fake-copied-text")
        assertEquals(listOf("fake-copied-text"), clipboard.writes)
        assertEquals("fake-copied-text", clipboard.stored)
        assertEquals(1, scheduler.entries.size)
        assertEquals(SIXTY_SECONDS_MS, scheduler.entries[0].delayMs)
        assertEquals(SIXTY_SECONDS_MS, SENSITIVE_CLIPBOARD_CLEAR_MS)
    }

    @Test fun `scheduled clear wipes the clipboard when it still holds the copied text`() {
        copier.copy("fake-copied-text")
        scheduler.fireActive()
        assertNull(clipboard.stored)
        assertEquals(1, clipboard.clearCount)
    }

    @Test fun `scheduled clear leaves newer clipboard content alone`() {
        copier.copy("fake-copied-text")
        clipboard.stored = "copied later by the user"
        scheduler.fireActive()
        assertEquals("copied later by the user", clipboard.stored)
        assertEquals(0, clipboard.clearCount)
    }

    @Test fun `a newer copy supersedes the earlier pending clear even if it fires`() {
        copier.copy("first-fake-text")
        copier.copy("second-fake-text")
        assertTrue(scheduler.entries[0].cancelled)
        scheduler.entries[0].action()
        assertEquals("second-fake-text", clipboard.stored)
        scheduler.fireActive()
        assertNull(clipboard.stored)
    }
}

/** In-memory clipboard stand-in shared with the PC connect rows test. */
internal class FakeSensitiveClipboardPort : SensitiveClipboardPort {
    var stored: String? = null
    val writes = mutableListOf<String>()
    var clearCount = 0

    override fun readText(): String? = stored

    override fun writeSensitive(text: String) {
        writes += text
        stored = text
    }

    override fun clear() {
        clearCount++
        stored = null
    }
}

/** Scheduler stand-in: scheduled actions fire only when the test says so. */
internal class FakeDelayedScheduler : DelayedScheduler {
    internal class Entry(
        val delayMs: Long,
        val action: () -> Unit,
    ) {
        var cancelled = false
    }

    val entries = mutableListOf<Entry>()

    override fun schedule(
        delayMs: Long,
        action: () -> Unit,
    ): ScheduledHandle {
        val entry = Entry(delayMs, action)
        entries += entry
        return ScheduledHandle { entry.cancelled = true }
    }

    fun fireActive() {
        entries.filter { !it.cancelled }.forEach { it.action() }
    }
}
