package dev.clavent.selfadb

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PrivilegedShellsTest {
    @Test fun `shizuku ready always wins over a paired self-adb link`() {
        assertEquals(
            ShellTransport.SHIZUKU,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = true, selfAdbPaired = true),
        )
        assertEquals(
            ShellTransport.SHIZUKU,
            PrivilegedShells.select(sdkInt = 36, shizukuReady = true, selfAdbPaired = false),
        )
    }

    @Test fun `self-adb is the fallback only when shizuku is not ready`() {
        assertEquals(
            ShellTransport.SELF_ADB,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = false),
        )
    }

    @Test fun `self-adb stays disabled below Android 12`() {
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 30, shizukuReady = false, selfAdbPaired = true),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 29, shizukuReady = false, selfAdbPaired = true),
        )
        assertTrue(PrivilegedShells.isSupported(31))
        assertTrue(!PrivilegedShells.isSupported(30))
    }

    @Test fun `disabling the adb path reports NONE when shizuku is down but keeps shizuku preference`() {
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true, selfAdbEnabled = false),
        )
        assertEquals(
            ShellTransport.SELF_ADB,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true, selfAdbEnabled = true),
        )
        assertEquals(
            ShellTransport.SHIZUKU,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = true, selfAdbPaired = true, selfAdbEnabled = false),
        )
    }

    @Test fun `the default backend choice is both with shizuku first`() {
        assertEquals(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST, PrivilegedShells.choice())
        assertTrue(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST.allowsShizuku)
        assertTrue(PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST.includesSelfAdb)
    }

    @Test fun `both tries shizuku first and only then falls back to self-adb`() {
        val both = PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST
        assertEquals(
            ShellTransport.SHIZUKU,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = true, selfAdbPaired = true, choice = both),
        )
        assertEquals(
            ShellTransport.SELF_ADB,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true, choice = both),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = false, choice = both),
        )
    }

    @Test fun `shizuku only never falls back to a paired self-adb link`() {
        val shizukuOnly = PrivilegedBackendChoice.SHIZUKU_ONLY
        assertTrue(shizukuOnly.allowsShizuku)
        assertFalse(shizukuOnly.includesSelfAdb)
        assertEquals(
            ShellTransport.SHIZUKU,
            PrivilegedShells.select(sdkInt = 36, shizukuReady = true, selfAdbPaired = true, choice = shizukuOnly),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true, choice = shizukuOnly),
        )
    }

    @Test fun `self-adb only never uses a ready shizuku`() {
        val selfAdbOnly = PrivilegedBackendChoice.SELF_ADB_ONLY
        assertFalse(selfAdbOnly.allowsShizuku)
        assertTrue(selfAdbOnly.includesSelfAdb)
        assertEquals(
            ShellTransport.SELF_ADB,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = true, selfAdbPaired = true, choice = selfAdbOnly),
        )
        assertEquals(
            ShellTransport.SELF_ADB,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = false, selfAdbPaired = true, choice = selfAdbOnly),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 31, shizukuReady = true, selfAdbPaired = false, choice = selfAdbOnly),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(
                sdkInt = 31,
                shizukuReady = true,
                selfAdbPaired = true,
                selfAdbEnabled = false,
                choice = selfAdbOnly,
            ),
        )
        assertEquals(
            ShellTransport.NONE,
            PrivilegedShells.select(sdkInt = 30, shizukuReady = true, selfAdbPaired = true, choice = selfAdbOnly),
        )
    }

    @Test fun `the configured choice provider drives the live choice`() {
        PrivilegedShells.configure { PrivilegedBackendChoice.SELF_ADB_ONLY }
        try {
            assertEquals(PrivilegedBackendChoice.SELF_ADB_ONLY, PrivilegedShells.choice())
        } finally {
            PrivilegedShells.configure { PrivilegedBackendChoice.BOTH_SHIZUKU_FIRST }
        }
    }

    @Test fun `the exit marker is parsed off the end of the output`() {
        assertEquals(0 to "hello\n", AdbWirelessShell.parseExitMarker("hello\n__CLAVENT_EXIT__0\n"))
        assertEquals(3 to "oops\n", AdbWirelessShell.parseExitMarker("oops\n__CLAVENT_EXIT__3\n"))
        assertEquals(-1 to "no marker", AdbWirelessShell.parseExitMarker("no marker"))
        assertEquals(42 to "", AdbWirelessShell.parseExitMarker("__CLAVENT_EXIT__42\n"))
    }

    @Test fun `the wrapped command carries the exit marker`() {
        val wrapped = AdbWirelessShell.wrapCommand("settings get global adb_wifi_enabled")
        assertTrue(wrapped.startsWith("settings get global adb_wifi_enabled"))
        assertTrue(wrapped.contains("__CLAVENT_EXIT__"))
        assertTrue(wrapped.contains("$?"))
    }

    @Test fun `an over-long command is refused before any connection`() =
        runBlocking {
            var contacted = false
            val shell =
                AdbWirelessShell {
                    contacted = true
                    throw IOException("must not connect")
                }
            val result = shell.exec("x".repeat(3000), 1000)
            assertEquals(-1, result.code)
            assertFalse(contacted)
        }
}
