package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The /proc status walk that end() uses to reach the engine inside proot (no ProcessHandle on Android). */
class ProcStatusLinkTest {
    private fun status(
        uid: Int = 10331,
        ppid: Int = 1103,
    ) = """
        Name:	proot
        Umask:	0077
        State:	S (sleeping)
        Tgid:	10295
        Pid:	10295
        PPid:	$ppid
        Uid:	$uid	$uid	$uid	$uid
        Gid:	$uid	$uid	$uid	$uid
        """.trimIndent()

    @Test fun `our own process links to its parent`() {
        assertEquals(1103L, statusLink(status(), myUid = "10331"))
    }

    @Test fun `another app's process never links`() {
        assertNull(statusLink(status(uid = 10250), myUid = "10331"))
    }

    @Test fun `a kernel thread never links`() {
        assertNull(statusLink(status(ppid = 0), myUid = "10331"))
        // kthreadd's children: uid 0, never ours.
        assertNull(statusLink(status(uid = 0, ppid = 2), myUid = "10331"))
    }

    @Test fun `missing or broken fields are ignored`() {
        assertNull(statusLink("Name:\tbroken\n", myUid = "10331"))
        assertNull(statusLink("", myUid = "10331"))
        assertEquals(1103L, statusLink("PPid:\t1103\nUid:\t10331\t10331\t10331\t10331\n", myUid = "10331"))
    }
}
