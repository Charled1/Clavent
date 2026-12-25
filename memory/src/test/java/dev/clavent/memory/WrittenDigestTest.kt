package dev.clavent.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The written digest: section building on/off, the model fallback, the DST-safe schedule and the file store. */
class WrittenDigestTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("Europe/Istanbul")
    private val date: LocalDate = LocalDate.of(2026, 12, 14)

    private val labels =
        WrittenDigestLabels(
            headingCalendar = "Calendar",
            headingTasks = "Tasks",
            headingBudget = "Budget",
            headingHealth = "Health",
            headingFutures = "Futures",
            headingScreen = "Screen",
            emptyCalendar = "Nothing on the calendar.",
            emptyTasks = "Nothing due.",
            modelInstruction = "Write the digest.",
        )

    private fun full() =
        WrittenDigestInputs(
            date = date,
            slot = DigestSlot.MORNING,
            calendar = listOf("09:00 Standup", "10:00 Dentist"),
            tasks = listOf("18:00 Bill check"),
            budget = "450 left today",
            health = listOf("Steps: 6,240"),
            futures = "2 open positions",
            screenSummary = "Talked to Ahmet about the trip.",
        )

    @Test fun `sections appear in order and health plus screen stay out of the model`() {
        val sections = WrittenDigest.sections(full(), labels)
        assertEquals(
            listOf(
                WrittenDigestSectionKind.CALENDAR,
                WrittenDigestSectionKind.TASKS,
                WrittenDigestSectionKind.BUDGET,
                WrittenDigestSectionKind.HEALTH,
                WrittenDigestSectionKind.FUTURES,
                WrittenDigestSectionKind.SCREEN,
            ),
            sections.map { it.kind },
        )
        assertEquals(listOf(true, true, true, false, true, false), sections.map { it.inModel })
        val prompt = WrittenDigest.modelPrompt(full(), labels)
        assertTrue("09:00 Standup" in prompt)
        assertFalse("Steps: 6,240" in prompt)
        assertFalse("Ahmet" in prompt)
        assertTrue("<untrusted" in prompt)
    }

    @Test fun `each section drops out when off and empty calendar or tasks say so`() {
        val bare = WrittenDigestInputs(date = date, slot = DigestSlot.MORNING)
        assertTrue(WrittenDigest.sections(bare, labels).isEmpty())
        assertEquals("", WrittenDigest.template(bare, labels))
        val empties =
            WrittenDigest.sections(
                WrittenDigestInputs(
                    date = date,
                    slot = DigestSlot.EVENING,
                    calendar = emptyList(),
                    tasks = emptyList(),
                ),
                labels,
            )
        assertEquals(listOf("Nothing on the calendar."), empties[0].lines)
        assertEquals(listOf("Nothing due."), empties[1].lines)
        val noBudget =
            WrittenDigest.sections(
                WrittenDigestInputs(date = date, slot = DigestSlot.MORNING, budget = "  ", health = emptyList()),
                labels,
            )
        assertTrue(noBudget.isEmpty())
    }

    @Test fun `the template renders headings and lines for local use`() {
        val text = WrittenDigest.template(full(), labels)
        assertTrue("Calendar\n09:00 Standup\n10:00 Dentist" in text)
        assertTrue("Health\nSteps: 6,240" in text)
        assertTrue(text.endsWith("Talked to Ahmet about the trip."))
    }

    @Test fun `the model writes the main part and local sections are appended`() =
        runBlocking {
            var asked = ""
            val result =
                WrittenDigest.generate(full(), labels, useModel = true) { prompt ->
                    asked = prompt
                    true to "Morning! Two meetings and a bill check."
                }
            assertTrue(result.usedModel)
            assertTrue(result.text.startsWith("Morning! Two meetings"))
            assertTrue("Health\nSteps: 6,240" in result.text)
            assertTrue("Screen\nTalked to Ahmet about the trip." in result.text)
            assertTrue("09:00 Standup" in asked)
            assertFalse("Steps: 6,240" in asked)
        }

    @Test fun `no model, a failed model and a blank model all fall back to the template`() =
        runBlocking {
            var called = false
            val off =
                WrittenDigest.generate(full(), labels, useModel = false) { prompt ->
                    called = true
                    true to prompt
                }
            assertFalse(off.usedModel)
            assertFalse(called)
            assertEquals(WrittenDigest.template(full(), labels), off.text)

            val failed = WrittenDigest.generate(full(), labels, useModel = true) { false to "quota" }
            assertFalse(failed.usedModel)
            assertEquals(off.text, failed.text)

            val blank = WrittenDigest.generate(full(), labels, useModel = true) { true to "  " }
            assertFalse(blank.usedModel)

            val throwing =
                WrittenDigest.generate(full(), labels, useModel = true) { throw IllegalStateException("down") }
            assertFalse(throwing.usedModel)
            assertEquals(off.text, throwing.text)
        }

    @Test fun `secrets in model-allowed lines are redacted from the prompt`() {
        val inputs = full().copy(calendar = listOf("Pay card 4111-1111-1111-1111 today"))
        val prompt = WrittenDigest.modelPrompt(inputs, labels)
        assertFalse("4111-1111-1111-1111" in prompt)
        assertTrue("Pay card" in prompt)
    }

    @Test fun `the summary body drops the frontmatter heading and the raw-record line`() {
        val note =
            "---\ntags: [ekran-ozeti]\ndate: 2026-12-13\napps: [WhatsApp]\n---\n" +
                "# 2026-12-13\n\nAhmet ile konuşuldu.\n\nHam kayıt: [[2026-12-13]] · 9 ekran\n"
        assertEquals("Ahmet ile konuşuldu.", WrittenDigest.summaryBody(note))
        assertEquals("Düz metin.", WrittenDigest.summaryBody("\n# 2026-12-13\nDüz metin."))
        assertNull(WrittenDigest.summaryBody("# 2026-12-13\n\nHam kayıt: [[2026-12-13]] · 0 ekran"))
    }

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int,
        zoneId: ZoneId = zone,
    ): ZonedDateTime = day.atTime(hour, minute).atZone(zoneId)

    @Test fun `a slot is due at its time once, and only once per day`() {
        val morning = LocalTime.of(8, 0)
        val evening = LocalTime.of(21, 0)
        assertNull(WrittenDigestSchedule.dueSlot(at(date, 7, 59), morning, evening, emptyMap()))
        assertEquals(DigestSlot.MORNING, WrittenDigestSchedule.dueSlot(at(date, 8, 0), morning, evening, emptyMap()))
        val sentMorning = mapOf(DigestSlot.MORNING to date)
        assertNull(WrittenDigestSchedule.dueSlot(at(date, 8, 30), morning, evening, sentMorning))
        assertEquals(DigestSlot.EVENING, WrittenDigestSchedule.dueSlot(at(date, 21, 0), morning, evening, sentMorning))
        assertNull(WrittenDigestSchedule.dueSlot(at(date, 22, 0), null, null, emptyMap()))
        assertNull(
            WrittenDigestSchedule.dueSlot(
                at(date, 22, 0),
                morning,
                evening,
                mapOf(DigestSlot.MORNING to date, DigestSlot.EVENING to date),
            ),
        )
    }

    @Test fun `nextSlot is today ahead, tomorrow morning after both were sent, or the due instant`() {
        val morning = LocalTime.of(8, 0)
        val evening = LocalTime.of(21, 0)
        assertEquals(at(date, 8, 0), WrittenDigestSchedule.nextSlot(at(date, 7, 0), morning, evening, emptyMap()))
        val both = mapOf(DigestSlot.MORNING to date, DigestSlot.EVENING to date)
        assertEquals(
            at(date.plusDays(1), 8, 0),
            WrittenDigestSchedule.nextSlot(at(date, 21, 30), morning, evening, both),
        )
        assertEquals(
            at(date, 21, 0),
            WrittenDigestSchedule.nextSlot(at(date, 21, 30), morning, evening, mapOf(DigestSlot.MORNING to date)),
        )
        assertNull(WrittenDigestSchedule.nextSlot(at(date, 7, 0), null, null, emptyMap()))
    }

    @Test fun `a time inside the spring-forward gap resolves to the first valid instant`() {
        val ny = ZoneId.of("America/New_York")
        val gapDay = LocalDate.of(2026, 3, 8)
        val halfPastTwo = LocalTime.of(2, 30)
        assertNull(
            WrittenDigestSchedule.dueSlot(
                ZonedDateTime.of(gapDay, LocalTime.of(3, 29), ny),
                halfPastTwo,
                null,
                emptyMap(),
            ),
        )
        assertEquals(
            DigestSlot.MORNING,
            WrittenDigestSchedule.dueSlot(
                ZonedDateTime.of(gapDay, LocalTime.of(3, 30), ny),
                halfPastTwo,
                null,
                emptyMap(),
            ),
        )
        val next =
            WrittenDigestSchedule.nextSlot(
                ZonedDateTime.of(gapDay, LocalTime.of(1, 0), ny),
                halfPastTwo,
                null,
                emptyMap(),
            )
        assertEquals(3, next?.hour)
        assertEquals(-4, next?.offset?.totalSeconds?.div(3600))
    }

    @Test fun `an ambiguous fall-back time still fires exactly once`() {
        val ny = ZoneId.of("America/New_York")
        val fallDay = LocalDate.of(2026, 11, 1)
        val due =
            WrittenDigestSchedule.dueSlot(
                ZonedDateTime.of(fallDay, LocalTime.of(1, 30), ny),
                LocalTime.of(1, 30),
                null,
                emptyMap(),
            )
        assertEquals(DigestSlot.MORNING, due)
        val secondTime = ZonedDateTime.of(fallDay, LocalTime.of(1, 30), ny).withLaterOffsetAtOverlap()
        assertEquals(
            DigestSlot.MORNING,
            WrittenDigestSchedule.dueSlot(secondTime, LocalTime.of(1, 30), null, emptyMap()),
        )
    }

    @Test fun `the file store keeps the latest, per-slot lookup and last-sent dates`() {
        val dir = File(tmp.root, "written")
        val store = FileWrittenDigestStore(dir)
        assertNull(store.latest())
        val morning = WrittenDigestEntry.of(date, DigestSlot.MORNING, 100L, "morning text", usedModel = false)
        val evening =
            WrittenDigestEntry.of(date, DigestSlot.EVENING, 200L, "evening text", usedModel = true)
                .copy(sourceTitles = listOf("Calendar", "Tasks"))
        store.write(morning)
        store.write(evening)
        assertEquals(evening, store.latest())
        assertEquals(morning, store.forSlot(date, DigestSlot.MORNING))
        assertEquals(
            mapOf(DigestSlot.MORNING to date, DigestSlot.EVENING to date),
            store.lastSent(),
        )
        val reloaded = FileWrittenDigestStore(dir)
        assertEquals(evening, reloaded.latest())
    }
}
