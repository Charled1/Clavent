package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP 3b-3: with a remote embedding provider picked, memory recall ranks by vector similarity —
 * but a secret-like record is never sent off the phone, and any failure falls back to the local
 * keyword recall that stays the default.
 */
class EmbeddingRecallTest {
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

    private fun memory(
        id: String,
        text: String,
        at: Long = 1_000L,
    ) = UserMemory(
        id = id,
        kind = MemoryKind.FACT,
        text = text,
        createdAt = at,
        updatedAt = at,
        provenance = MemoryProvenance.MODEL,
    )

    private fun freshStore(): UserMemoryStore {
        var tick = 1_000_000L
        return UserMemoryStore(FakeSecrets()) { tick++ }
    }

    private fun UserMemoryStore.saved(text: String): UserMemory {
        val result = save(MemoryKind.FACT, text)
        assertTrue("expected save to succeed, got $result", result is MemorySaveResult.Saved)
        return (result as MemorySaveResult.Saved).memory
    }

    @Test fun planningBalancesRelevantGoalsDecisionsAndPreferencesWithinExistingCaps() {
        val records =
            (1..8).map { memory("fact$it", "Maraton notu $it", 2000L) } +
                listOf(
                    memory("other", "Tatil hedefim Eylül"),
                    memory("goal", "Maraton hedefim dört saat"),
                    memory("decision", "Maraton için antrenörle çalışmaya karar verdim"),
                    memory("pref", "Maraton antrenmanında sabahı tercih ederim").copy(kind = MemoryKind.PREFERENCE),
                    memory("expired", "Maraton hedefim beş saat", 3000L).copy(expiresAt = 4000L),
                )
        val selected = MemoryRecall.selectRecall(records, "Maraton planı yap", 5000L)
        assertEquals(listOf("goal", "decision", "pref"), selected.take(3).map { it.id })
        assertEquals(MemoryRecall.MAX_ITEMS, selected.size)
        assertFalse(selected.any { it.id == "expired" || it.id == "other" })
    }

    @Test fun deletionDuringEmbeddingTakesEffectBeforeAttachment() =
        runBlocking {
            val store = freshStore()
            val record = store.saved("My marathon goal is four hours")
            val auto = MemoryAuto(store, complete = { null })
            auto.embedder = {
                store.delete(record.id)
                listOf(listOf(1.0), listOf(1.0))
            }
            assertEquals("", auto.recallAsync("marathon plan"))
        }

    @Test fun `a secret-like record is never among the texts sent for embedding`() {
        val tea = memory("1", "Prefers tea at breakfast")
        val secret = memory("2", "My password is hunter2! for tea accounts")

        val prepared = EmbeddingRecall.prepare("what tea for breakfast", listOf(tea, secret))

        assertEquals(listOf("what tea for breakfast", tea.text), prepared.texts)
        assertFalse(prepared.texts.any { "hunter2" in it })
        assertEquals(listOf(tea), prepared.memories)
    }

    @Test fun `a secret inside the query is redacted before it leaves the phone`() {
        val prepared = EmbeddingRecall.prepare("my password is hunter2! what tea", emptyList())
        assertFalse(prepared.texts.first().contains("hunter2"))
        assertTrue(prepared.texts.first().contains("[redacted:"))
    }

    @Test fun `cosine ranks identical and orthogonal vectors at the extremes`() {
        assertEquals(1.0, EmbeddingRecall.cosine(listOf(1.0, 0.0), listOf(1.0, 0.0)), 0.0001)
        assertEquals(0.0, EmbeddingRecall.cosine(listOf(1.0, 0.0), listOf(0.0, 1.0)), 0.0001)
        assertEquals(0.0, EmbeddingRecall.cosine(listOf(0.0, 0.0), listOf(1.0, 0.0)), 0.0001)
        assertEquals(0.0, EmbeddingRecall.cosine(listOf(1.0), listOf(1.0, 2.0)), 0.0001)
    }

    @Test fun `embedding recall picks the nearest record and drops far ones`() {
        val tea = memory("1", "Prefers tea at breakfast", at = 2_000L)
        val home = memory("2", "Lives in Istanbul", at = 3_000L)
        val prepared = EmbeddingRecall.prepare("tea", listOf(home, tea))
        val vectors = listOf(listOf(1.0, 0.0), listOf(0.0, 1.0), listOf(0.9, 0.1))

        assertEquals(listOf(tea), EmbeddingRecall.select(prepared, vectors))
    }

    @Test fun `async recall uses the embedding ranking when a provider is picked`() =
        runBlocking {
            val store = freshStore()
            store.saved("Prefers tea at breakfast")
            store.saved("Lives in Istanbul")
            val auto = MemoryAuto(store, complete = { null })
            var sent: List<String>? = null
            auto.embedder = { texts ->
                sent = texts
                listOf(listOf(1.0, 0.0), listOf(0.0, 1.0), listOf(1.0, 0.0))
            }

            val prefix = auto.recallAsync("breakfast drink please")

            assertTrue(prefix.contains("Prefers tea at breakfast"))
            assertFalse(prefix.contains("Lives in Istanbul"))
            assertEquals(
                listOf("breakfast drink please", "Lives in Istanbul", "Prefers tea at breakfast").sorted(),
                sent!!.sorted(),
            )
        }

    @Test fun `async recall falls back to keyword recall when embedding fails`() =
        runBlocking {
            val store = freshStore()
            store.saved("Prefers tea at breakfast")
            val auto = MemoryAuto(store, complete = { null })
            auto.embedder = { error("provider down") }

            assertTrue(auto.recallAsync("is tea served at breakfast?").contains("Prefers tea at breakfast"))
        }

    @Test fun `async recall without a provider is the local keyword recall`() =
        runBlocking {
            val store = freshStore()
            store.saved("Prefers tea at breakfast")
            val auto = MemoryAuto(store, complete = { null })

            assertFalse(auto.hasRemoteRecall())
            assertTrue(auto.recallAsync("is tea served at breakfast?").contains("Prefers tea at breakfast"))
        }
}
