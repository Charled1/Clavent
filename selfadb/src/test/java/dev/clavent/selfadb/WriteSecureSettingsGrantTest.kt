package dev.clavent.selfadb

import dev.clavent.shizuku.ShellResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class WriteSecureSettingsGrantTest {
    @Test fun `the grant command is exactly the fixed constant for our package`() {
        assertEquals(
            "pm grant dev.clavent android.permission.WRITE_SECURE_SETTINGS",
            WriteSecureSettingsGrant.commandFor("dev.clavent"),
        )
        assertEquals(
            "pm grant dev.clavent.forge android.permission.WRITE_SECURE_SETTINGS",
            WriteSecureSettingsGrant.commandFor("dev.clavent.forge"),
        )
        assertEquals("android.permission.WRITE_SECURE_SETTINGS", WriteSecureSettingsGrant.PERMISSION)
    }

    @Test fun `the grant command refuses anything that is not a plain package name`() {
        assertThrows(IllegalArgumentException::class.java) {
            WriteSecureSettingsGrant.commandFor("dev.clavent; reboot")
        }
        assertThrows(IllegalArgumentException::class.java) {
            WriteSecureSettingsGrant.commandFor("dev.clavent android.permission.INTERNET")
        }
        assertThrows(IllegalArgumentException::class.java) {
            WriteSecureSettingsGrant.commandFor("Dev.Claudephone")
        }
        assertThrows(IllegalArgumentException::class.java) {
            WriteSecureSettingsGrant.commandFor("clavent")
        }
    }

    @Test fun `the grant never execs without a connect link and retries once`() =
        runBlocking {
            var links = 0
            var execs = 0
            val code =
                WriteSecureSettingsGrant.attemptGrant(
                    ensureLink = {
                        links++
                        throw IOException("no link")
                    },
                    execOnce = {
                        execs++
                        ShellResult(0, "")
                    },
                )
            assertEquals(-1, code)
            assertEquals(WriteSecureSettingsGrant.MAX_ATTEMPTS, links)
            assertEquals(0, execs)
        }

    @Test fun `the grant retries once after a failed exec and then reports success`() =
        runBlocking {
            var execs = 0
            val code =
                WriteSecureSettingsGrant.attemptGrant(
                    ensureLink = {},
                    execOnce = {
                        execs++
                        ShellResult(if (execs == 1) 13 else 0, "")
                    },
                )
            assertEquals(0, code)
            assertEquals(2, execs)
        }

    @Test fun `the grant stops at two attempts when exec keeps failing`() =
        runBlocking {
            var execs = 0
            val code =
                WriteSecureSettingsGrant.attemptGrant(
                    ensureLink = {},
                    execOnce = {
                        execs++
                        throw IOException("shell died")
                    },
                )
            assertEquals(-1, code)
            assertEquals(WriteSecureSettingsGrant.MAX_ATTEMPTS, execs)
        }
}
