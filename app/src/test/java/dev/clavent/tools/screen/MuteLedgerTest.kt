package dev.clavent.tools.screen

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MuteLedgerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sent = mutableListOf<String>()

    private fun ledger(mode: String?) =
        MuteLedger(tmp.root.resolve("muted.txt")) { cmd ->
            sent += cmd
            0 to
                if (!cmd.startsWith("cmd appops get")) {
                    ""
                } else if (mode == null) {
                    "No operations."
                } else {
                    "PLAY_AUDIO: $mode; time=+1m"
                }
        }

    @Test fun `unmute restores the mode the app had before, not always allow`() =
        runBlocking {
            val l = ledger("ignore")
            l.mute("com.music")
            assertEquals("com.music", l.muted())
            l.unmute()
            assertEquals("cmd appops set 'com.music' PLAY_AUDIO ignore", sent.last())
            assertNull(l.muted())
        }

    @Test fun `an app with no recorded mode goes back to default`() =
        runBlocking {
            val l = ledger(null)
            l.mute("com.video")
            l.unmute()
            assertEquals("cmd appops set 'com.video' PLAY_AUDIO default", sent.last())
        }

    @Test fun `a mute survives the process dying and is restored by the next one`() =
        runBlocking {
            ledger("allow").mute("com.radio")
            sent.clear()
            val next = ledger("deny")
            assertEquals("com.radio", next.muted())
            next.unmute()
            assertEquals(listOf("cmd appops set 'com.radio' PLAY_AUDIO allow"), sent)
            assertNull(ledger("deny").muted())
        }
}
