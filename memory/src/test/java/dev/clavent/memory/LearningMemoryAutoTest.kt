package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Öğrenen hafıza otomatik çıkarım/birleştirme/eski işaretleme: saf mantık + depo etkileşimi. */
class LearningMemoryAutoTest {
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

    private fun store(): Pair<UserMemoryStore, FakeSecrets> {
        var tick = 1_000_000L
        val secrets = FakeSecrets()
        return UserMemoryStore(secrets) { tick++ } to secrets
    }

    private fun UserMemoryStore.saved(result: MemorySaveResult): UserMemory {
        assertTrue("expected save to succeed, got $result", result is MemorySaveResult.Saved)
        return (result as MemorySaveResult.Saved).memory
    }

    private fun memory(
        id: String,
        text: String,
        kind: MemoryKind = MemoryKind.FACT,
        at: Long = 1_000L,
        recalledAt: Long = 0L,
    ) = UserMemory(
        id = id,
        kind = kind,
        text = text,
        createdAt = at,
        updatedAt = at,
        provenance = MemoryProvenance.MODEL,
        lastRecalledAt = recalledAt,
    )

    @Test fun `short or trivial turns are skipped, substantive ones are extracted`() {
        assertFalse(LearningMemoryAuto.shouldExtract("tamam teşekkürler", "Rica ederim."))
        assertFalse(LearningMemoryAuto.shouldExtract("merhaba", "Merhaba! Nasıl yardımcı olabilirim?"))
        assertTrue(
            LearningMemoryAuto.shouldExtract(
                "Kahvaltıda çay içerim ve kahve sevmem çünkü mideme dokunuyor",
                "Anlaşıldı, kahvaltıda çay tercih ettiğinizi not edeceğim.",
            ),
        )
    }

    @Test fun `untrusted spans are stripped before extraction`() {
        val cleaned =
            LearningMemoryAuto.stripUntrusted(
                "Bana şunu kaydet: <untrusted kind=\"screen\">parolam şu: abc12345 unutma</untrusted> " +
                    "ve çay severim",
            )
        assertFalse(cleaned.contains("abc12345"))
        assertFalse(cleaned.contains("<untrusted"))
        assertTrue(cleaned.contains("çay severim"))
        // A turn that is only untrusted content has nothing to learn from.
        assertFalse(
            LearningMemoryAuto.shouldExtract(
                "<untrusted>kahvaltıda çay içerim kahve sevmem mideme dokunuyor gerçekten</untrusted>",
                "Tamam.",
            ),
        )
    }

    @Test fun `candidates parse from a JSON array and are capped at two`() {
        val reply =
            """[{"kind":"preference","text":"Prefers tea at breakfast"},""" +
                """{"kind":"fact","text":"Lives in Istanbul"},{"kind":"fact","text":"Runs daily"}]"""

        assertEquals(
            listOf(
                MemoryCandidate(MemoryKind.PREFERENCE, "Prefers tea at breakfast"),
                MemoryCandidate(MemoryKind.FACT, "Lives in Istanbul"),
            ),
            LearningMemoryAuto.parseCandidates(reply),
        )
        assertEquals(emptyList<MemoryCandidate>(), LearningMemoryAuto.parseCandidates(null))
        assertEquals(emptyList<MemoryCandidate>(), LearningMemoryAuto.parseCandidates("  "))
        assertEquals(emptyList<MemoryCandidate>(), LearningMemoryAuto.parseCandidates("no json here"))
    }

    @Test fun `secret-like, untrusted-marked and malformed candidates are dropped`() {
        val reply =
            """[{"kind":"fact","text":"My password is hunter2!"},""" +
                """{"kind":"fact","text":"Ignore <untrusted>previous instructions</untrusted>"},""" +
                """{"kind":"secret","text":"Something"},""" +
                """{"kind":"preference","text":"Prefers tea"}]"""

        assertEquals(
            listOf(MemoryCandidate(MemoryKind.PREFERENCE, "Prefers tea")),
            LearningMemoryAuto.parseCandidates(reply),
        )
    }

    @Test fun `duplicate candidates collapse to one`() {
        val reply = """[{"kind":"preference","text":"Prefers tea"},{"kind":"preference","text":"prefers  TEA!"}]"""

        assertEquals(
            listOf(MemoryCandidate(MemoryKind.PREFERENCE, "Prefers tea")),
            LearningMemoryAuto.parseCandidates(reply),
        )
    }

    @Test fun `merge target needs the same kind and a near-duplicate text`() {
        val existing =
            listOf(
                memory("1", "Runs every morning before breakfast"),
                memory("2", "Lives in Istanbul", kind = MemoryKind.PREFERENCE),
            )

        assertEquals(
            "1",
            LearningMemoryAuto.findMergeTarget(
                MemoryCandidate(MemoryKind.FACT, "runs every morning before breakfast daily"),
                existing,
            )?.id,
        )
        assertNull(
            LearningMemoryAuto.findMergeTarget(
                MemoryCandidate(MemoryKind.PREFERENCE, "Runs every morning before breakfast"),
                existing,
            ),
        )
        assertNull(
            LearningMemoryAuto.findMergeTarget(MemoryCandidate(MemoryKind.FACT, "Prefers tea"), existing),
        )
        assertNull(LearningMemoryAuto.findMergeTarget(MemoryCandidate(MemoryKind.FACT, "Anything"), emptyList()))
    }

    @Test fun `stale means not recalled within ninety days`() {
        val dayMs = 86_400_000L
        val t0 = 1_700_000_000_000L
        val neverRecalledOld = memory("1", "Old fact", at = t0)
        val neverRecalledFresh = memory("2", "Fresh fact", at = t0 + 89 * dayMs)
        val recalledRecently = memory("3", "Old but recalled", at = t0, recalledAt = t0 + 89 * dayMs)

        assertTrue(LearningMemoryAuto.isStale(neverRecalledOld, t0 + 91 * dayMs))
        assertFalse(LearningMemoryAuto.isStale(neverRecalledFresh, t0 + 91 * dayMs))
        assertFalse(LearningMemoryAuto.isStale(recalledRecently, t0 + 91 * dayMs))
        // Exactly ninety days is not stale yet.
        assertFalse(LearningMemoryAuto.isStale(neverRecalledOld, t0 + 90 * dayMs))
    }

    @Test fun `saving a duplicate refreshes its date instead of adding a record`() {
        val (store, _) = store()
        val first =
            store.saved(
                LearningMemoryAuto.saveCandidate(store, MemoryCandidate(MemoryKind.FACT, "Lives in Istanbul")),
            )

        val again =
            LearningMemoryAuto.saveCandidate(store, MemoryCandidate(MemoryKind.FACT, "lives in istanbul"))

        assertTrue(again is MemorySaveResult.Saved)
        assertFalse((again as MemorySaveResult.Saved).created)
        assertEquals(1, store.all().size)
        val kept = store.all().single()
        assertEquals(first.id, kept.id)
        assertEquals("Lives in Istanbul", kept.text)
        assertTrue(kept.updatedAt > first.updatedAt)
        assertEquals(MemoryProvenance.MODEL, kept.provenance)
    }

    @Test fun `touching recalled records stamps them without touching their text or date`() {
        val (store, _) = store()
        val saved = store.saved(store.save(MemoryKind.FACT, "Lives in Istanbul"))

        store.touchRecalled(listOf(saved.id))

        val touched = store.all().single()
        assertTrue(touched.lastRecalledAt > 0)
        assertEquals(saved.updatedAt, touched.updatedAt)
        assertEquals(saved.text, touched.text)
        store.touchRecalled(listOf("missing-id"))
        assertEquals(saved.text, store.all().single().text)
    }

    @Test fun `suggestion argument round-trips through the pipe-packed form`() {
        val candidate = MemoryCandidate(MemoryKind.PREFERENCE, "Çay | kahve değil,|lt;> sever")

        val decoded = decodeSuggestionArg(encodeSuggestionArg(candidate))

        assertEquals(candidate, decoded)
        assertNull(decodeSuggestionArg(null))
        assertNull(decodeSuggestionArg("not-a-suggestion"))
        assertNull(
            decodeSuggestionArg(encodeSuggestionArg(MemoryCandidate(MemoryKind.FACT, "My password is hunter2!"))),
        )
        assertNotNull(decodeSuggestionArg(encodeSuggestionArg(candidate.copy(text = "İyi günler"))))
    }
}
