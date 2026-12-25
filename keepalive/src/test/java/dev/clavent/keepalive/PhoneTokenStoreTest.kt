package dev.clavent.keepalive

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/** F7 (2.0 report item 27): phone-mcp tokens live in the encrypted secret store, never plain prefs. */
class PhoneTokenStoreTest {
    private class FakeSecrets : ProviderSecrets {
        val map = mutableMapOf<String, String>()

        override fun get(name: String): String? = map[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) map.remove(name) else map[name] = value
        }

        override fun has(name: String): Boolean = map.containsKey(name)
    }

    private val secrets = FakeSecrets()
    private val legacy = mutableMapOf<String, String>()
    private var now = 1_700_000_000_000L
    private val store =
        TokenStore.PhoneTokenStore(
            secrets,
            legacyGet = { legacy[it] },
            legacyClear = { legacy.remove(it) },
            nowMs = { now },
        )

    private fun mainToken() = store.mainToken()

    private fun taskToken() = store.taskToken()

    @Test fun legacyMainTokenMigratesOnceAndPlainCopyIsDeleted() {
        legacy["token"] = "legacy-main-token"
        assertEquals("legacy-main-token", mainToken())
        assertEquals("legacy-main-token", secrets.get(ProviderSecrets.PHONE_MCP_TOKEN))
        assertFalse("plain copy must be gone", legacy.containsKey("token"))
        assertEquals("legacy-main-token", mainToken())
    }

    @Test fun legacyTaskTokenMigratesWithExpiryAndPlainCopyIsDeleted() {
        legacy["taskToken"] = "legacy-task-token"
        assertEquals("legacy-task-token", taskToken())
        assertEquals("legacy-task-token", secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN))
        assertFalse(legacy.containsKey("taskToken"))
        val expiry = secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN_EXPIRES_AT)?.toLongOrNull()
        assertEquals(now + TokenStore.TASK_TOKEN_TTL_MS, expiry)

        now += TokenStore.TASK_TOKEN_TTL_MS + 1
        val rotated = taskToken()
        assertNotEquals("legacy-task-token", rotated)
        assertEquals(rotated, secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN))
        assertFalse(legacy.containsKey("taskToken"))
    }

    @Test fun unexpiredTaskTokenIsKept() {
        val minted = taskToken()
        assertTrue(minted.isNotBlank())
        assertEquals(minted, taskToken())
    }

    @Test fun missingTokensAreMintedIntoSecretsOnly() {
        val main = mainToken()
        assertTrue(main.isNotBlank())
        assertEquals(main, secrets.get(ProviderSecrets.PHONE_MCP_TOKEN))
        assertTrue(legacy.isEmpty())
    }

    @Test fun rotateMintsBothTokensAndClearsPlainCopies() {
        legacy["token"] = "old-main"
        legacy["taskToken"] = "old-task"
        val main = store.rotate()
        assertNotEquals("old-main", main)
        assertEquals(main, secrets.get(ProviderSecrets.PHONE_MCP_TOKEN))
        assertNotEquals("old-task", secrets.get(ProviderSecrets.PHONE_MCP_TASK_TOKEN))
        assertTrue("no plain token may survive a rotate", legacy.isEmpty())
    }

    /** Shared store whose reads are slow, so two first-time callers overlap. */
    private class SlowSecrets : ProviderSecrets {
        val map = ConcurrentHashMap<String, String>()

        override fun get(name: String): String? {
            Thread.sleep(SLOW_MS)
            return map[name]
        }

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) map.remove(name) else map[name] = value
        }

        override fun has(name: String): Boolean = map.containsKey(name)
    }

    @Test fun concurrentFirstCallersShareOneMainToken() {
        val shared = SlowSecrets()
        val tokens = ConcurrentLinkedQueue<String>()
        val threads =
            List(4) {
                Thread {
                    tokens += TokenStore.PhoneTokenStore(shared, legacyGet = { null }, legacyClear = {}).mainToken()
                }
            }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals("every caller must see the same token", 1, tokens.toSet().size)
        assertEquals(tokens.first(), shared.map[ProviderSecrets.PHONE_MCP_TOKEN])
    }

    @Test fun aStoredTokenThatFailsToReadOnceIsNotReplaced() {
        secrets.map[ProviderSecrets.PHONE_MCP_TOKEN] = "kept-token"
        var failures = 1
        val flaky =
            object : ProviderSecrets by secrets {
                override fun get(name: String): String? = if (name == ProviderSecrets.PHONE_MCP_TOKEN && failures-- > 0) null else secrets.get(name)
            }
        val token = TokenStore.PhoneTokenStore(flaky, legacyGet = { null }, legacyClear = {}, sleep = {}).mainToken()
        assertEquals("kept-token", token)
        assertEquals("kept-token", secrets.map[ProviderSecrets.PHONE_MCP_TOKEN])
    }

    private companion object {
        const val SLOW_MS = 30L
    }
}
