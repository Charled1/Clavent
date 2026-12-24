package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserMemoryStoreTest {
    private class FakeSecrets : ProviderSecrets {
        val values = mutableMapOf<String, String>()
        var unreadable = false

        override fun get(name: String) = if (unreadable) null else values[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) values.remove(name) else values[name] = value
        }

        override fun has(name: String) = values.containsKey(name)
    }

    private fun UserMemoryStore.saved(result: MemorySaveResult): UserMemory {
        assertTrue("expected save to succeed, got $result", result is MemorySaveResult.Saved)
        return (result as MemorySaveResult.Saved).memory
    }

    @Test fun savesEditsDeletesAndRoundtripsThroughProviderSecrets() {
        val secrets = FakeSecrets()
        var tick = 1_000L
        val store = UserMemoryStore(secrets) { tick++ }
        val first = store.saved(store.save(MemoryKind.FACT, "  I live in Istanbul  "))
        assertEquals("I live in Istanbul", first.text)
        assertEquals(MemoryProvenance.USER, first.provenance)
        assertEquals(1_000L, first.createdAt)
        assertEquals(1_000L, first.updatedAt)

        val reopened = UserMemoryStore(secrets) { tick++ }
        assertEquals(listOf(first), reopened.all())

        val edited = reopened.saved(reopened.save(MemoryKind.PREFERENCE, "Prefer short replies", first.id))
        assertEquals(first.id, edited.id)
        assertEquals(first.createdAt, edited.createdAt)
        assertEquals(MemoryKind.PREFERENCE, edited.kind)
        assertEquals(1, reopened.all().size)

        assertTrue(reopened.delete(first.id))
        assertFalse(reopened.delete(first.id))
        assertTrue(UserMemoryStore(secrets).all().isEmpty())
    }

    @Test fun provenanceSurvivesTheEncryptedRoundtrip() {
        val secrets = FakeSecrets()
        val store = UserMemoryStore(secrets)
        val model = store.saved(store.save(MemoryKind.FACT, "Model note", provenance = MemoryProvenance.MODEL))
        assertEquals(MemoryProvenance.MODEL, model.provenance)
        assertEquals(MemoryProvenance.MODEL, UserMemoryStore(secrets).all().single().provenance)
    }

    @Test fun staleWritesAreRejectedWithoutOverwritingTheNewerMemory() {
        var tick = 100L
        val store = UserMemoryStore(FakeSecrets()) { tick++ }
        val first = store.saved(store.save(MemoryKind.FACT, "first"))
        val second = store.saved(store.save(MemoryKind.FACT, "second", first.id, expectedUpdatedAt = first.updatedAt))
        assertEquals("second", store.all().single().text)
        assertEquals(
            MemorySaveResult.Rejected(MemoryRejection.STALE_WRITE),
            store.save(MemoryKind.FACT, "stale", first.id, expectedUpdatedAt = first.updatedAt),
        )
        assertEquals(second, store.all().single())
    }

    @Test fun rejectsEverySecretClassWithoutWritingOrEchoingIt() {
        val secrets = FakeSecrets()
        val store = UserMemoryStore(secrets)
        val existing = store.saved(store.save(MemoryKind.FACT, "I prefer tea"))
        val before = secrets.values.getValue(UserMemoryStore.KEY)
        val secretTexts =
            listOf(
                "My password is hunter2!",
                "Doğrulama kodum 123456",
                "Card number: 4111 1111 1111 1111",
                "API key: sk-abcdefghij-klmnopqrstuvwxyz",
            )
        secretTexts.forEach { secret ->
            val result = store.save(MemoryKind.FACT, secret, existing.id)
            assertEquals(MemorySaveResult.Rejected(MemoryRejection.SECRET_LIKE), result)
            assertFalse(result.toString().contains(secret))
            assertEquals(before, secrets.values.getValue(UserMemoryStore.KEY))
            assertEquals(listOf(existing), store.all())
        }
    }

    @Test fun rejectsBlankOverlongAndUnknownEdits() {
        val store = UserMemoryStore(FakeSecrets())
        assertEquals(MemorySaveResult.Rejected(MemoryRejection.EMPTY), store.save(MemoryKind.FACT, "   "))
        assertEquals(
            MemorySaveResult.Rejected(MemoryRejection.TOO_LONG),
            store.save(MemoryKind.FACT, "x".repeat(UserMemoryStore.MAX_TEXT_CHARS + 1)),
        )
        assertEquals(
            MemorySaveResult.Rejected(MemoryRejection.UNKNOWN_ID),
            store.save(MemoryKind.FACT, "valid", "missing"),
        )
        assertTrue(store.all().isEmpty())
        assertEquals(
            UserMemoryStore.MAX_TEXT_CHARS,
            store.saved(store.save(MemoryKind.FACT, "x".repeat(UserMemoryStore.MAX_TEXT_CHARS))).text.length,
        )
    }

    @Test fun enforcesItemLimitWithoutSilentEvictionAndStillAllowsEditing() {
        val secrets = FakeSecrets()
        var tick = 0L
        val store = UserMemoryStore(secrets) { tick++ }
        repeat(UserMemoryStore.MAX_ITEMS) { index -> store.saved(store.save(MemoryKind.FACT, "memory $index")) }
        val first = store.all().last()
        assertEquals(UserMemoryStore.MAX_ITEMS, store.all().size)

        assertEquals(
            MemorySaveResult.Rejected(MemoryRejection.ITEM_LIMIT),
            store.save(MemoryKind.FACT, "one too many"),
        )
        assertEquals(UserMemoryStore.MAX_ITEMS, store.all().size)
        assertTrue(store.all().any { it.id == first.id })

        val edited = store.saved(store.save(MemoryKind.PREFERENCE, "edited at capacity", first.id))
        assertEquals(MemoryKind.PREFERENCE, edited.kind)
        assertEquals(UserMemoryStore.MAX_ITEMS, store.all().size)
    }

    @Test fun enforcesTotalTextLimit() {
        val store = UserMemoryStore(FakeSecrets())
        repeat(UserMemoryStore.MAX_TOTAL_CHARS / UserMemoryStore.MAX_TEXT_CHARS) {
            store.saved(store.save(MemoryKind.FACT, "x".repeat(UserMemoryStore.MAX_TEXT_CHARS)))
        }
        assertEquals(UserMemoryStore.MAX_TOTAL_CHARS, store.all().sumOf { it.text.length })
        assertEquals(
            MemorySaveResult.Rejected(MemoryRejection.TOTAL_LIMIT),
            store.save(MemoryKind.FACT, "x".repeat(UserMemoryStore.MAX_TEXT_CHARS)),
        )
    }

    @Test fun undecryptableValueIsNeverOverwritten() {
        val secrets = FakeSecrets()
        secrets.values[UserMemoryStore.KEY] = "ciphertext-that-cannot-be-decrypted"
        secrets.unreadable = true
        val store = UserMemoryStore(secrets)
        assertTrue(store.all().isEmpty())
        assertEquals(MemorySaveResult.Rejected(MemoryRejection.UNREADABLE), store.save(MemoryKind.FACT, "valid"))
        assertFalse(store.delete("anything"))
        assertEquals("ciphertext-that-cannot-be-decrypted", secrets.values.getValue(UserMemoryStore.KEY))
    }

    @Test fun deleteAllClearsEveryMemoryAndReportsTheCount() {
        val secrets = FakeSecrets()
        val store = UserMemoryStore(secrets)
        store.saved(store.save(MemoryKind.FACT, "first"))
        store.saved(store.save(MemoryKind.PREFERENCE, "second"))
        assertEquals(2, store.deleteAll())
        assertTrue(store.all().isEmpty())
        assertTrue(UserMemoryStore(secrets).all().isEmpty())
        assertEquals(0, store.deleteAll())
    }

    @Test fun deleteAllOnEmptyStoreReportsZero() {
        assertEquals(0, UserMemoryStore(FakeSecrets()).deleteAll())
    }

    @Test fun deleteAllNeverOverwritesAnUnreadableValue() {
        val secrets = FakeSecrets()
        secrets.values[UserMemoryStore.KEY] = "ciphertext-that-cannot-be-decrypted"
        secrets.unreadable = true
        assertEquals(0, UserMemoryStore(secrets).deleteAll())
        assertEquals("ciphertext-that-cannot-be-decrypted", secrets.values.getValue(UserMemoryStore.KEY))
    }

    @Test fun corruptEncryptedValueIsNeverOverwritten() {
        val secrets = FakeSecrets()
        secrets.values[UserMemoryStore.KEY] = "not valid json"
        val store = UserMemoryStore(secrets)
        assertTrue(store.all().isEmpty())
        assertEquals(MemorySaveResult.Rejected(MemoryRejection.UNREADABLE), store.save(MemoryKind.FACT, "valid"))
        assertFalse(store.delete("anything"))
        assertEquals("not valid json", secrets.values.getValue(UserMemoryStore.KEY))
    }
}
