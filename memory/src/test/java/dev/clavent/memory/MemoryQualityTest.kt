package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Roadmap item 5: contradictions are resolved, what the user forgot stays forgotten, recall is personal. */
class MemoryQualityTest {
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

    private val secrets = FakeSecrets()
    private var clock = 1_800_000_000_000L
    private val store = UserMemoryStore(secrets) { clock++ }

    private fun saved(
        text: String,
        kind: MemoryKind = MemoryKind.FACT,
        by: MemoryProvenance = MemoryProvenance.MODEL,
    ): UserMemory = (store.save(kind, text, provenance = by) as MemorySaveResult.Saved).memory

    private fun auto(
        reply: String?,
        silently: Boolean = true,
    ) = MemoryAuto(store, complete = { reply }, silently = { silently }, now = { clock })

    private fun learn(
        auto: MemoryAuto,
        user: String = "Bundan böyle her şeyi buna göre ayarlamanı istiyorum, bilgin olsun",
    ): List<MemoryCandidate> {
        val offered = mutableListOf<MemoryCandidate>()
        runBlocking { auto.extract(user, "Tamam, not ettim.") { offered += it } }
        return offered
    }

    @Test fun deletingAGoalDuringExtractionCannotResurrectIt() {
        val goal = saved("Maraton hedefim dört saat")
        val memory =
            MemoryAuto(store, complete = {
                store.delete(goal.id)
                """[{"kind":"fact","text":"Maraton hedefim üç saat","replaces":1}]"""
            }, silently = { true }, now = { clock })
        assertTrue(learn(memory).isEmpty())
        assertTrue(store.all().isEmpty())
    }

    @Test fun changingOneRecordDuringExtractionDoesNotLoseTheRestOfTheChat() {
        val goal = saved("Maraton hedefim dört saat")
        val memory =
            MemoryAuto(store, complete = {
                store.save(MemoryKind.FACT, "Maraton hedefim beş saat", existingId = goal.id)
                store.save(MemoryKind.FACT, "Arabam 2019 model")
                """[{"kind":"fact","text":"Arabam 2018 model"},{"kind":"fact","text":"Kızımın adı Defne"}]"""
            }, silently = { true }, now = { clock })
        assertTrue(learn(memory).isEmpty())
        assertEquals(
            setOf("Maraton hedefim beş saat", "Arabam 2019 model", "Kızımın adı Defne"),
            store.all().map { it.text }.toSet(),
        )
    }

    @Test fun aStaleSuggestionCannotOverwriteANewerDecision() {
        val goal = saved("Maraton hedefim dört saat")
        val candidate = MemoryCandidate(MemoryKind.FACT, "Maraton hedefim üç saat", replacesId = goal.id, replacesText = goal.text)
        store.save(MemoryKind.FACT, "Maraton hedefim beş saat", existingId = goal.id)
        assertEquals(MemorySaveResult.Rejected(MemoryRejection.STALE_WRITE), auto(null).save(candidate))
        assertEquals("Maraton hedefim beş saat", store.all().single().text)
    }

    @Test fun forgettingARevisedGoalAlsoForgetsItsOldValue() {
        val goal = saved("Maraton hedefim dört saat")
        store.learn(MemoryCandidate(MemoryKind.FACT, "Maraton hedefim üç saat"), goal)
        store.delete(goal.id)
        assertTrue(store.isForgotten(goal.text))
    }

    // ---- Contradictions ----

    @Test fun `a nearly identical sentence with a different value updates the memory`() {
        saved("Kullanıcı hafta içi sabah işe saat 8'de başlıyor")

        learn(auto("""[{"kind":"fact","text":"Kullanıcı hafta içi sabah işe saat 9'da başlıyor"}]"""))

        val kept = store.all().single()
        assertEquals("Kullanıcı hafta içi sabah işe saat 9'da başlıyor", kept.text)
        assertEquals("Kullanıcı hafta içi sabah işe saat 8'de başlıyor", kept.previous)
    }

    @Test fun `a contradiction the model points at replaces the old memory`() {
        saved("Kahveyi severek içer")
        val home = saved("Ankara'da yaşıyor")
        var prompt = ""
        val auto =
            MemoryAuto(store, complete = {
                prompt = it
                val number = Regex("(\\d+)\\. Ankara'da").find(it)!!.groupValues[1]
                """[{"kind":"fact","text":"İzmir'de oturuyor","replaces":$number}]"""
            }, silently = { true }, now = { clock })

        learn(auto, "Geçen ay İzmir'e taşındım, artık orada oturuyorum haberin olsun")

        assertTrue(prompt.contains("Ankara'da yaşıyor"))
        assertEquals(setOf("Kahveyi severek içer", "İzmir'de oturuyor"), store.all().map { it.text }.toSet())
        assertEquals(home.id, store.all().first { it.previous.isNotEmpty() }.id)
    }

    @Test fun `what the user wrote is never replaced without asking`() {
        val mine = saved("Ankara'da yaşıyor", by = MemoryProvenance.USER)

        val offered = learn(auto("""[{"kind":"fact","text":"İzmir'de oturuyor","replaces":1}]"""))

        assertEquals("Ankara'da yaşıyor", store.all().single().text)
        assertEquals(mine.id, offered.single().replacesId)
        assertEquals("Ankara'da yaşıyor", offered.single().replacesText)
        auto(null).save(decodeSuggestionArg(encodeSuggestionArg(offered.single()))!!)
        assertEquals(listOf("İzmir'de oturuyor"), store.all().map { it.text })
    }

    @Test fun `a twin sentence about another day is asked about, not swallowed`() {
        saved("Her pazartesi akşamı iş çıkışı spor salonunda pilates dersine gidiyor")
        val twin = """[{"kind":"fact","text":"Her çarşamba akşamı iş çıkışı spor salonunda pilates dersine gidiyor"}]"""

        val offered = learn(auto(twin))

        assertEquals(1, offered.size)
        assertTrue(store.all().single().text.contains("pazartesi"))
    }

    @Test fun `an invalid replacement number creates a new memory instead of losing one`() {
        saved("Ankara'da yaşıyor")
        learn(auto("""[{"kind":"fact","text":"İki kedisi var","replaces":7}]"""))
        assertEquals(2, store.all().size)
    }

    @Test fun `a replaced memory can be taken back and is not flipped again`() {
        val old = saved("Ankara'da yaşıyor")
        val reply = """[{"kind":"fact","text":"İzmir'de oturuyor","replaces":1}]"""
        learn(auto(reply))

        assertTrue(store.revert(old.id))
        assertEquals("Ankara'da yaşıyor", store.all().single().text)
        assertEquals("", store.all().single().previous)
        assertTrue(learn(auto(reply)).isEmpty())
        assertEquals("Ankara'da yaşıyor", store.all().single().text)
    }

    @Test fun `a known fact is neither offered nor stored again`() {
        saved("Ankara'da yaşıyor")
        assertTrue(learn(auto("""[{"kind":"fact","text":"ankara'da yaşıyor."}]""", silently = false)).isEmpty())
        assertEquals(1, store.all().size)
    }

    // ---- Forgetting ----

    @Test fun `a forgotten memory is not learned again in other words order or suffixes`() {
        val gone = saved("Kullanıcı sabahları sahilde koşuyor")
        store.delete(gone.id)

        val offered = learn(auto("""[{"kind":"fact","text":"Sabahları sahilde koşuyor"}]""", silently = false))

        assertTrue(offered.isEmpty())
        assertTrue(store.all().isEmpty())
        assertFalse("the forgotten text must not stay behind", secrets.values.values.any { "sahilde" in it })
    }

    @Test fun `forgetting one fact does not block a different one`() {
        store.delete(saved("Ankara'da yaşıyor").id)
        learn(auto("""[{"kind":"fact","text":"İzmir'de yaşıyor"}]"""))
        assertEquals(listOf("İzmir'de yaşıyor"), store.all().map { it.text })
    }

    @Test fun `the user can save a forgotten fact again and the block expires`() {
        store.delete(saved("Sabahları sahilde koşuyor").id)
        assertTrue(store.isForgotten("Sabahları sahilde koşuyor"))
        saved("Sabahları sahilde koşuyor", by = MemoryProvenance.USER)
        assertFalse(store.isForgotten("Sabahları sahilde koşuyor"))

        store.delete(store.all().single().id)
        clock += UserMemoryStore.FORGOTTEN_FOR_MS + 10
        assertFalse(store.isForgotten("Sabahları sahilde koşuyor"))
    }

    @Test fun `an ignored suggestion is not offered again`() {
        val auto = auto("""[{"kind":"preference","text":"Pencere kenarını tercih ediyor"}]""", silently = false)
        auto.dismiss(learn(auto).single())
        assertTrue(learn(auto).isEmpty())
    }

    @Test fun `deleting everything also clears the forgotten marks`() {
        store.delete(saved("Sabahları sahilde koşuyor").id)
        saved("Ankara'da yaşıyor")
        store.deleteAll()
        assertTrue(secrets.values.isEmpty())
    }

    @Test fun `a temporary fact stops being used after its date`() {
        val today = Instant.ofEpochMilli(clock).atZone(ZoneId.systemDefault()).toLocalDate()
        val until = today.plusDays(3)
        learn(auto("""[{"kind":"fact","text":"Diyette, tatlı yemiyor","until":"$until"}]"""))
        val memory = store.all().single()

        assertTrue(memory.expiresAt > clock)
        assertEquals(1, MemoryRecall.selectRecall(store.all(), "tatlı önerir misin", clock).size)
        assertEquals(0, MemoryRecall.selectRecall(store.all(), "tatlı önerir misin", memory.expiresAt).size)
        val past = LearningMemoryAuto.parseCandidates("""[{"kind":"fact","text":"Tatilde","until":"2020-01-01"}]""")
        assertTrue(past.isEmpty())
    }

    @Test fun `a refreshed memory is not stale even when it was last recalled long ago`() {
        val memory = UserMemory("1", MemoryKind.FACT, "x", 1, updatedAt = clock, lastRecalledAt = 5)
        assertFalse(LearningMemoryAuto.isStale(memory, clock + 1_000))
    }

    // ---- Recall ----

    @Test fun `Turkish suffixes still find the memory and filler words do not`() {
        val coffee = saved("Kahveyi sade içer")
        val car = saved("Arabası için her yıl kasko yaptırıyor")

        fun hit(query: String) = MemoryRecall.selectRecall(store.all(), query, clock)
        assertEquals(listOf(coffee), hit("bana bir kahve öner"))
        assertEquals(listOf(car), hit("arabamın muayenesi ne zaman"))
        assertTrue(hit("bunun için her gün ne yapmalıyım").isEmpty())
        assertEquals(2, hit("hakkımda ne biliyorsun").size)
    }

    @Test fun `how the user wants to be answered rides along with every message`() {
        val short = saved("Kısa cevap verilmesini istiyor", MemoryKind.PREFERENCE)
        saved("Ankara'da yaşıyor")
        assertEquals(listOf(short), MemoryRecall.selectRecall(store.all(), "dolar kaç lira", clock))

        store.setAlways(short.id, false)
        assertTrue(MemoryRecall.selectRecall(store.all(), "dolar kaç lira", clock).isEmpty())
    }

    @Test fun `the rarer word decides which memory comes first`() {
        saved("Yemek olarak makarna sever")
        saved("Yemek olarak pilav sever")
        saved("Yemek olarak balık yemez")
        val top = MemoryRecall.selectRecall(store.all(), "yemek için balık alsam mı", clock).first()
        assertEquals("Yemek olarak balık yemez", top.text)
    }

    @Test fun `recall lines carry their date so the newer one wins`() {
        val memory = UserMemory("1", MemoryKind.FACT, "Ankara'da yaşıyor", 1, updatedAt = clock)
        val line = MemoryRecall.formatRecall(listOf(memory)).lines().last()
        assertTrue(line, Regex("- Ankara'da yaşıyor \\(\\d{4}-\\d{2}-\\d{2}\\)").matches(line))
        assertEquals("Ankara'da yaşıyor", MemoryRecall.lineText(line.removePrefix("- ")))
        assertEquals("eski satır", MemoryRecall.lineText("eski satır"))
    }

    @Test fun `embedding recall also respects the off switch and drops weak matches`() =
        runBlocking {
            saved("Ankara'da yaşıyor")
            var asked = 0
            val off = MemoryAuto(store, complete = { null }, useSaved = { false })
            off.embedder = {
                asked++
                it.map { listOf(1.0) }
            }
            assertEquals("", off.recallAsync("ankara"))
            assertEquals(0, asked)

            val prepared = EmbeddingRecall.prepare("tatil", store.all())
            assertTrue(EmbeddingRecall.select(prepared, listOf(listOf(1.0, 0.0), listOf(0.1, 1.0))).isEmpty())
        }

    @Test fun `saved memories are still used when only learning is off`() {
        saved("Kahveyi sade içer")
        val auto = MemoryAuto(store, complete = { null }, autoLearn = { false }, useSaved = { true })
        assertTrue(auto.recall("kahve yapalım").contains("Kahveyi sade"))
    }

    @Test fun `unchanged memories are embedded only once and forgotten ones leave the cache`() =
        runBlocking {
            val sent = mutableListOf<List<String>>()
            val cache = EmbeddingCache()
            val embed: suspend (List<String>) -> List<List<Double>>? = { texts ->
                sent += texts
                texts.map { listOf(it.length.toDouble()) }
            }
            assertEquals(3, cache.vectors("m", listOf("soru", "a", "bb"), embed)!!.size)
            assertEquals(listOf(listOf(5.0), listOf(1.0)), cache.vectors("m", listOf("soru2", "a"), embed))
            cache.vectors("m", listOf("soru", "a", "bb"), embed)
            cache.vectors("other", listOf("soru", "a"), embed)
            assertEquals(
                listOf(listOf("soru", "a", "bb"), listOf("soru2"), listOf("soru", "bb"), listOf("soru", "a")),
                sent,
            )
            assertNull(cache.vectors("m", listOf("q", "new")) { null })
        }

    // ---- Learning ----

    @Test fun `every turn since the last extraction is read, not only the fourth`() {
        val turns = LearningTurns()
        val long = "Bu hafta sonu için bana güzel bir gezi planı hazırlar mısın"
        assertNull(turns.add(LearnTurn("Adım Murat", "Memnun oldum")))
        repeat(3) { assertNull(turns.add(LearnTurn("$long $it", "Olur"))) }
        val batch = turns.add(LearnTurn("$long son", "Olur"))!!
        assertEquals(5, batch.size)
        assertEquals("Adım Murat", batch.first().user)

        turns.finished(batch, ok = false)
        assertEquals(6, turns.add(LearnTurn("Bundan sonra bana abi de", "Tamam abi"))!!.size)
    }

    @Test fun `an explicit change is learned at once but a reminder is not one`() {
        assertEquals(1, LearningTurns().add(LearnTurn("Artık Ankara'da yaşıyorum", "Hayırlı olsun"))!!.size)
        assertNull(LearningTurns().add(LearnTurn("yarın sabah bunu bana hatırlat", "Kurdum")))
        assertNull(LearningTurns().add(LearnTurn("<untrusted>artık bunu hep hatırla tamam mı</untrusted>", "Peki")))
    }

    @Test fun `a correction of how something was done is learned at once`() {
        val corrections =
            listOf(
                "Bir daha sorulmadan mesaj gönderme lütfen",
                "Bir dahaki sefere önce takvime bak",
                "Hayır, öyle değil, tarihi gün ay yıl yaz",
                "Sana kısa yaz demiştim, neden uzattın",
                "Yine yanlış yaptın, toplamı alta koy",
                "Next time put the total at the bottom",
                "I told you to keep it short",
            )
        corrections.forEach { assertEquals(it, 1, LearningTurns().add(LearnTurn(it, "Haklısın, düzelttim"))?.size) }
        assertNull(LearningTurns().add(LearnTurn("Bir daha dener misin şunu", "Denedim")))
        assertNull(LearningTurns().add(LearnTurn("Annem ne demişti bana", "Bilmiyorum")))
    }

    @Test fun `the prompt turns a correction into what to do next time`() {
        val turns = listOf(LearnTurn("bir", "iki"))
        val prompt = LearningMemoryAuto.extractionPrompt(turns, emptyList(), LocalDate.of(2026, 12, 20))
        assertTrue(prompt.contains("corrects how the assistant did something"))
        assertTrue(prompt.contains("never turn it into permission"))
    }

    @Test fun `the prompt asks for the user's language and dates and hides secrets`() {
        val known =
            listOf(
                UserMemory("1", MemoryKind.FACT, "Ankara'da yaşıyor", 1, 1),
                UserMemory("2", MemoryKind.FACT, "şifrem: hunter2", 1, 1),
            )
        val prompt =
            LearningMemoryAuto.extractionPrompt(
                listOf(LearnTurn("bir", "iki"), LearnTurn("üç", "dört")),
                LearningMemoryAuto.knownFor(known, "bir"),
                LocalDate.of(2026, 12, 19),
            )
        assertTrue(prompt.contains("2026-12-19"))
        assertTrue(prompt.contains("language the user writes in"))
        assertTrue(prompt.contains("User: bir\nAssistant: iki\nUser: üç\nAssistant: dört"))
        assertFalse(prompt.contains("hunter2"))
    }

    @Test fun `a fenced multi-line reply is understood`() {
        val reply = "```json\n[\n  {\n    \"kind\": \"fact\",\n    \"text\": \"İki kedisi var\"\n  }\n]\n```"
        assertEquals("İki kedisi var", LearningMemoryAuto.parseCandidates(reply).single().text)
    }

    @Test fun forgottenRecordCannotReturnFromSearchOrNewSummaries() {
        val fact = saved("Prefers morning train departures", MemoryKind.PREFERENCE)
        val tmp = java.nio.file.Files.createTempDirectory("digest-test").toFile()
        try {
            val raw = FileDigestStore { tmp }
            val day = LocalDate.of(2026, 10, 10)
            raw.write(day, "Report: ${fact.text}. Other facts from the day.")
            assertTrue(store.delete(fact.id))
            val fresh = UserMemoryStore(secrets) { clock++ }
            val guarded = RecallDigests(raw, fresh)
            assertNull(guarded.read(day))
            assertNull(guarded.latest())
            assertTrue(guarded.search("morning").isEmpty())
            assertTrue(guarded.all().isEmpty())
            assertTrue(runCatching { guarded.write(day, fact.text) }.isFailure)
            guarded.write(day, "The garden has purple flowers.")
            assertTrue(guarded.read(day)!!.contains("garden"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun savedChatOriginIsExactAndSurvivesCorrection() {
        assertEquals("", chatMemorySource("../other"))
        assertEquals("", chatMemorySource("a".repeat(150)))
        val old = saved("Prefers trains", MemoryKind.PREFERENCE)
        store.setSource(old.id, chatMemorySource("abc-123"))
        store.save(old.kind, "Prefers ferries", old.id)
        val row = UserMemoryStore(secrets) { clock++ }.all().single()
        assertEquals("chat:abc-123", row.source)
        assertEquals(row.source, row.changes.single().source)
        assertEquals("user_edit", row.changes.single().reason)
    }

    @Test fun userCorrectionSurvivesRestartAndStaleDeletionIsRefused() {
        val old = saved("Prefers morning train departures", MemoryKind.PREFERENCE)
        store.setSource(old.id, "task:travel")
        val text = "Prefers evening train departures"
        store.save(old.kind, text, old.id)
        val reopened = UserMemoryStore(secrets) { clock++ }
        val current = reopened.all().single()
        val change = current.changes.single()
        assertEquals("task:travel", change.source)
        assertEquals("user_edit", change.reason)
        assertEquals(current.updatedAt, change.at)
        assertFalse(reopened.deleteIfUnchanged(old))
        val offered = learn(auto("""[{"kind":"preference","text":"Prefers afternoon train departures"}]"""))
        assertEquals(old.id, offered.single().replacesId)
        assertEquals(text, store.all().single().text)
        assertTrue(reopened.deleteIfUnchanged(current))
        val again = UserMemoryStore(secrets) { clock++ }
        assertTrue(again.isForgotten(text))
        assertTrue(MemoryAuto(again, complete = { null }, useSaved = { true }).recall("train departures").isEmpty())
        assertTrue(learn(auto("""[{"kind":"preference","text":"Prefers evening train departures"}]""")).isEmpty())
        assertTrue(again.all().isEmpty())
    }

    @Test fun sameReadReusesVectorsOnlyWithinOneAccountAndSourceSnapshot() =
        runBlocking {
            var calls = 0
            val cache = EmbeddingCache()

            suspend fun read(
                account: String,
                source: String,
            ) = cache.vectors(account, listOf("query", source)) { texts ->
                calls++
                texts.map { listOf(1.0) }
            }
            read("a", "one")
            read("a", "one")
            assertEquals(1, calls)
            read("a", "two")
            read("b", "two")
            assertEquals(3, calls)
            assertEquals(2, cache.release())
            assertEquals(0, cache.release())
            read("b", "two")
            assertEquals(4, calls)
        }
}
