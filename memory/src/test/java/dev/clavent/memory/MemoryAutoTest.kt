package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Öğrenen hafıza: tur öncesi hatırlama (≤5 kayıt, ≤800 karakter) ve tur sonrası çıkarım akışı. */
class MemoryAutoTest {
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

    private fun freshStore(): UserMemoryStore {
        var tick = 1_000_000L
        return UserMemoryStore(FakeSecrets()) { tick++ }
    }

    private fun UserMemoryStore.savedText(
        kind: MemoryKind,
        text: String,
    ): UserMemory {
        val result = save(kind, text, provenance = MemoryProvenance.MODEL)
        assertTrue("expected save to succeed, got $result", result is MemorySaveResult.Saved)
        return (result as MemorySaveResult.Saved).memory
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

    private val longUserLine = "Kahvaltıda çay içerim ve kahve sevmem çünkü mideme dokunuyor her sabah"
    private val shortReply = "Anlaşıldı, kahvaltıda çay tercih ettiğinizi not edeceğim."
    private val teaJson = """[{"kind":"preference","text":"Prefers tea at breakfast"}]"""

    @Test fun `recall ranks by keyword overlap and excludes secret-like records`() {
        val tea = memory("1", "Prefers tea at breakfast")
        val home = memory("2", "Lives in Istanbul")
        val secret = memory("3", "My password is hunter2! for tea accounts")

        val picked = MemoryRecall.selectRecall(listOf(tea, home, secret), "what tea for breakfast")

        assertEquals(listOf(tea), picked)
    }

    @Test fun `recall falls back to recency for an empty query and stops at nothing relevant`() {
        val first = memory("1", "First fact", at = 3_000L)
        val second = memory("2", "Second fact", at = 2_000L)
        val third = memory("3", "Third fact", at = 1_000L)

        assertEquals(
            listOf(first, second, third),
            MemoryRecall.selectRecall(listOf(first, second, third), "   "),
        )
        assertEquals(
            emptyList<UserMemory>(),
            MemoryRecall.selectRecall(listOf(first, second), "unrelated zebra quantum"),
        )
    }

    @Test fun `recall is capped at five records and about eight hundred characters`() {
        val many = (1..8).map { i -> memory("$i", "fact number $i " + "x".repeat(20), at = 1_000L + i) }

        val picked = MemoryRecall.selectRecall(many, "fact number")

        assertEquals(5, picked.size)
        assertTrue("formatted recall exceeds the cap", MemoryRecall.formatRecall(picked).length <= 800)
        assertEquals("", MemoryRecall.formatRecall(emptyList()))
        // A single oversized record is cut to the cap instead of blowing past it.
        val huge = MemoryRecall.selectRecall(listOf(memory("h", "fact " + "y".repeat(900))), "fact")
        assertTrue(MemoryRecall.formatRecall(huge).length <= 800)
    }

    @Test fun `recall prefix attaches the relevant memory and stamps it recalled`() {
        val store = freshStore()
        store.savedText(MemoryKind.PREFERENCE, "Prefers tea at breakfast")
        val other = store.savedText(MemoryKind.FACT, "Lives in Istanbul")
        val auto = MemoryAuto(store, complete = { null })

        val prefix = auto.recall("is tea served at breakfast?")

        assertTrue(prefix.contains("Prefers tea at breakfast"))
        assertFalse(prefix.contains("Lives in Istanbul"))
        assertTrue(store.all().first { it.text.contains("tea") }.lastRecalledAt > 0)
        assertEquals(0L, store.all().first { it.id == other.id }.lastRecalledAt)
        assertEquals("", MemoryAuto(freshStore(), complete = { null }).recall("anything"))
    }

    @Test fun `extraction stays off when auto-learn is off`() =
        runBlocking {
            val store = freshStore()
            var called = false
            val auto =
                MemoryAuto(
                    store,
                    complete = {
                        called = true
                        teaJson
                    },
                    autoLearn = { false },
                )
            var suggested: MemoryCandidate? = null

            auto.extract(longUserLine, shortReply) { suggested = it }

            assertFalse(called)
            assertEquals(null, suggested)
            assertTrue(store.all().isEmpty())
        }

    @Test fun `extraction skips short turns without calling the model`() =
        runBlocking {
            var called = false
            val auto =
                MemoryAuto(
                    freshStore(),
                    complete = {
                        called = true
                        teaJson
                    },
                )

            auto.extract("tamam teşekkürler", shortReply) { error("must not suggest") }

            assertFalse(called)
        }

    @Test fun `a suggestion is offered, not saved, when saving without asking is off`() =
        runBlocking {
            val store = freshStore()
            val auto = MemoryAuto(store, complete = { teaJson })
            val offered = mutableListOf<MemoryCandidate>()

            auto.extract(longUserLine, shortReply) { offered += it }

            assertEquals(listOf(MemoryCandidate(MemoryKind.PREFERENCE, "Prefers tea at breakfast")), offered)
            assertTrue(store.all().isEmpty())
        }

    @Test fun `saving without asking stores the candidate and merges duplicates`() =
        runBlocking {
            val store = freshStore()
            store.savedText(MemoryKind.PREFERENCE, "Prefers tea at breakfast")
            val auto =
                MemoryAuto(
                    store,
                    complete = { """[{"kind":"preference","text":"prefers tea at breakfast!"}]""" },
                    silently = { true },
                )

            auto.extract(longUserLine, shortReply) { error("must not suggest") }

            assertEquals(1, store.all().size)
            assertEquals("Prefers tea at breakfast", store.all().single().text)
        }

    @Test fun `secret-like candidates from the model are neither saved nor suggested`() =
        runBlocking {
            val store = freshStore()
            val reply =
                """[{"kind":"fact","text":"My password is hunter2!"},""" +
                    """{"kind":"fact","text":"Lives in Istanbul"}]"""
            val auto =
                MemoryAuto(
                    store,
                    complete = { reply },
                    silently = { true },
                )
            val offered = mutableListOf<MemoryCandidate>()

            auto.extract(longUserLine, shortReply) { offered += it }

            assertTrue(offered.isEmpty())
            assertEquals(listOf("Lives in Istanbul"), store.all().map { it.text })
        }
}
