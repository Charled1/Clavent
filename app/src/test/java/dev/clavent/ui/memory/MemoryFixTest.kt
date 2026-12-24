package dev.clavent.ui.memory

import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.MemoryRejection
import dev.clavent.memory.MemorySaveResult
import dev.clavent.memory.UserMemory
import dev.clavent.memory.UserMemoryStore
import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Correcting a memory on the page goes through the real store: the source stays, a secret is refused. */
class MemoryFixTest {
    private class FakeSecrets : ProviderSecrets {
        val values = mutableMapOf<String, String>()

        override fun get(name: String) = values[name]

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

    @Test fun `editing a learned memory keeps its id and model source`() {
        var tick = 2_000L
        val store = UserMemoryStore(FakeSecrets()) { tick++ }
        val savedSave = store.save(MemoryKind.FACT, "Payday is on the 15th", provenance = MemoryProvenance.MODEL)
        val saved = store.saved(savedSave)

        val edited =
            store.saved(
                store.save(
                    kind = MemoryKind.FACT,
                    text = "Payday is on the 14th",
                    existingId = saved.id,
                    provenance = saved.provenance,
                    expectedUpdatedAt = saved.updatedAt,
                ),
            )

        assertEquals(saved.id, edited.id)
        assertEquals(MemoryProvenance.MODEL, edited.provenance)
        assertEquals("Payday is on the 14th", store.all().single().text)
    }

    @Test fun `a secret-like edit is rejected by the store, not half-saved`() {
        val store = UserMemoryStore(FakeSecrets())
        val saved = store.saved(store.save(MemoryKind.FACT, "Prefers tea"))

        val result =
            store.save(
                kind = MemoryKind.FACT,
                text = "My password is hunter2!",
                existingId = saved.id,
                provenance = saved.provenance,
                expectedUpdatedAt = saved.updatedAt,
            )

        assertEquals(MemorySaveResult.Rejected(MemoryRejection.SECRET_LIKE), result)
        assertEquals("Prefers tea", store.all().single().text)
    }
}
