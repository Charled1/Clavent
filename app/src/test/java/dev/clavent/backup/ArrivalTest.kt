package dev.clavent.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArrivalTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun manifest(app: String?) = BackupManifest(BackupManifest.FORMAT, "1", 1, appId = app)

    @Test fun `records of another install come to rest once, this install's own do not`() {
        val files = File(tmp.root, "dev.clavent.yeni/files").apply { mkdirs() }
        var quieted = 0
        Arrival.note(manifest("dev.clavent.yeni"), files)
        assertFalse(Arrival.settle(files) { quieted++ })
        // Today's Clavent writes no name yet.
        Arrival.note(manifest(null), files)
        assertTrue(Arrival.settle(files) { quieted++ })
        assertFalse(Arrival.settle(files) { quieted++ })
        assertEquals(1, quieted)
    }

    @Test fun `the paths of today's Clavent point here`() {
        val own = "dev.clavent.yeni"
        assertEquals("/data/user/0/dev.clavent.yeni/files/home", FormerPaths.rewriteLine("/data/user/0/dev.clavent/files/home", own))
        assertEquals("/data/user/0/dev.clavent.yeni/files/home", FormerPaths.rewriteLine("/data/user/0/dev.clavent.yeni/files/home", own))
        assertEquals("/data/data/dev.clavent.yeni", FormerPaths.rewriteLine("/data/data/dev.claudephone", own))
    }

    @Test fun `no key, password or token has a way into a backup`() {
        assertTrue(SecretNames.isExcludedPrefs("secrets"))
        for (name in listOf("accessToken", "refresh_token", "api_key", "lockPin", "dpopKey", "clientSecret", "password")) {
            assertTrue(name, SecretNames.isSecretKeyName(name))
        }
        assertFalse(SecretNames.isSecretKeyName("client.x"))
        assertTrue(BackupCatalog.DEFAULT_FILE_ROOTS.none { SecretNames.isSecretKeyName(it) })
    }
}
