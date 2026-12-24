package dev.clavent.memory

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyDigestTest {
    private lateinit var dir: File
    private lateinit var store: VaultStore
    private val digests by lazy { FileDigestStore({ File(dir, "Özetler") }) }
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 11, 12)

    private fun at(
        hour: Int,
        minute: Int,
    ) = ZonedDateTime.of(2026, 11, 12, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Before fun setUp() {
        dir = Files.createTempDirectory("vault").toFile()
        store = VaultStore({ dir }, { zone })
        store.append(VaultStore.Capture(at(9, 0), "WhatsApp", "Ahmet", "Akşam 8'de Kadıköy İskele'de buluşalım"))
        store.append(VaultStore.Capture(at(11, 30), "Chrome", "Kargo", "Takip numarası 7781234 yarın teslim"))
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    @Test fun `a summary is due only for a finished day that has a note and no summary`() {
        assertTrue(DailyDigest.due(listOf(day), hasSummary = false, yesterday = day))
        assertFalse(DailyDigest.due(listOf(day), hasSummary = true, yesterday = day))
        assertFalse(DailyDigest.due(listOf(day.minusDays(3)), hasSummary = false, yesterday = day))
        assertFalse(DailyDigest.due(emptyList(), hasSummary = false, yesterday = day))
    }

    @Test fun `the prompt carries the day as untrusted data and forbids tools`() {
        val p = DailyDigest.prompt(day, store.read(day))
        assertTrue("Araç kullanma" in p)
        assertTrue("<untrusted source=\"screen-memory\">" in p)
        assertTrue(p.indexOf("[09:00] WhatsApp — Ahmet") > p.indexOf("<untrusted"))
        assertTrue("Takip numarası 7781234" in p)
    }

    @Test fun `a very long day is thinned to fit one prompt but still spans the day`() {
        val many =
            (0 until 400).map {
                VaultStore.Entry(
                    day,
                    "%02d:%02d".format(it / 60 + 8, it % 60),
                    "App",
                    "",
                    "x".repeat(900) + " satır $it",
                )
            }
        val input = DailyDigest.digestInput(many)
        assertTrue(input.length <= DailyDigest.MAX_CHARS)
        assertTrue("[08:00]" in input)
        assertTrue(Regex("\\[1[2-4]:\\d\\d]").containsMatchIn(input))
    }

    @Test fun `summarize writes a journal note beside the raw notes and leaves them alone`() =
        runBlocking {
            var asked = ""
            val digest =
                DailyDigest(store, digests, ask = {
                        p,
                        _,
                    ->
                    asked = p
                    true to "## Öne çıkanlar\n- Ahmet ile akşam buluşma\n"
                }, zone = { zone })
            assertTrue(digest.summarize(day))
            assertTrue("Kadıköy" in asked)
            val note = digest.digests.read(day)!!
            assertTrue(note.startsWith("---\ntags: [ekran-ozeti]\ndate: 2026-11-12\napps: [WhatsApp, Chrome]\n---\n"))
            assertTrue("- Ahmet ile akşam buluşma" in note)
            assertTrue("Ham kayıt: [[2026-11-12]] · 2 ekran" in note)
            // The raw store neither lists nor deletes summaries.
            assertEquals(listOf(day), store.days())
            assertEquals(2, store.read(day).size)
            assertEquals(1, store.deleteAll())
            assertTrue(digest.digests.has(day))
        }

    @Test fun `nothing is written when Claude fails, answers blank, or the day is empty`() =
        runBlocking {
            val failing = DailyDigest(store, digests, ask = { _, _ -> false to "kota doldu" }, zone = { zone })
            assertFalse(failing.summarize(day))
            assertFalse(failing.digests.has(day))
            assertFalse(DailyDigest(store, digests, ask = { _, _ -> true to "  " }, zone = { zone }).summarize(day))
            var called = false
            val empty =
                DailyDigest(store, digests, ask = { _, _ ->
                    called = true
                    true to "x"
                }, zone = { zone })
            assertFalse(empty.summarize(day.plusDays(5)))
            assertFalse(called)
        }
}
