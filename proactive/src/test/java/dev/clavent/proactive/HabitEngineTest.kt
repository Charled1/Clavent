package dev.clavent.proactive

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** The habit engine end to end over a real feed file: one card a day, locally, with a draft the editor can open. */
class HabitEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("Europe/Istanbul")
    private val pkg = "com.example.mail"
    private var nowMs: Long = at(LocalDate.of(2026, 12, 14), 12, 0)
    private var memory = HabitMemory()
    private var enabled = true

    private fun at(
        date: LocalDate,
        hour: Int,
        minute: Int,
    ): Long = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private val text =
        HabitText(
            res = { id, args -> "r$id:" + args.joinToString(",") },
            pluralRes = { _, n -> "$n times" },
        )

    private fun signals() =
        HabitSignals(
            foreground =
                (7..10).map { HabitEvent(pkg, at(LocalDate.of(2026, 12, it), 8, 0)) },
        )

    private fun engine(feed: ProactiveFeed) =
        HabitEngine(
            feed = feed,
            text = text,
            inputs =
                HabitInputs(
                    signals = { signals() },
                    loadMemory = { memory },
                    saveMemory = { memory = it },
                    label = { it.uppercase() },
                ),
            enabled = { enabled },
            clock = { nowMs },
            zone = { zone },
        )

    @Test fun `one proposal a day becomes a feed card with a decodable draft, the next day another`() =
        runBlocking {
            val feed = ProactiveFeed(tmp.root) { nowMs }
            val engine = engine(feed)
            assertTrue(engine.runOnce())
            assertEquals(1, feed.cards.value.size)
            val card = feed.cards.value.single()
            assertEquals("habit:app:$pkg", card.kind)
            assertEquals(Route.FEED, card.route)
            assertEquals("habit:app:$pkg:2026-12-14", card.id)
            val task = HabitDrafts.taskFromAction(card.action)
            assertNotNull(task)
            assertEquals("weekly", task!!.trigger.type)
            assertEquals(listOf(1, 2, 3, 4, 5), task.trigger.days)
            assertEquals("08:00", task.trigger.time)
            assertEquals("2026-12-14", memory.lastShownDate)

            assertFalse(engine.runOnce())
            assertEquals(1, feed.cards.value.size)

            nowMs = at(LocalDate.of(2026, 12, 15), 12, 0)
            assertTrue(engine.runOnce())
            assertEquals(2, feed.cards.value.size)
            assertEquals("2026-12-15", memory.lastShownDate)
        }

    @Test fun `disabled, snoozed and muted patterns stay quiet`() =
        runBlocking {
            val feed = ProactiveFeed(tmp.root) { nowMs }
            val engine = engine(feed)
            enabled = false
            assertFalse(engine.runOnce())
            enabled = true
            memory = HabitMemoryCodec.snoozed(memory, "app:$pkg", LocalDate.of(2026, 12, 14))
            assertFalse(engine.runOnce())
            memory = HabitMemory()
            feed.mute("habit:app:$pkg")
            assertFalse(engine.runOnce())
            assertTrue(feed.cards.value.isEmpty())
        }

    @Test fun `the card never asks the decision gate and carries no prompt`() =
        runBlocking {
            val feed = ProactiveFeed(tmp.root) { nowMs }
            assertTrue(engine(feed).runOnce())
            val card = feed.cards.value.single()
            assertEquals(null, card.prompt)
            assertEquals(CardSource.RULE, card.source)
            val spec = HabitDrafts.decode(card.action)
            assertNotNull(spec)
            assertTrue(spec!!.name.isNotBlank() && spec.prompt.isNotBlank())
            assertEquals(ZonedDateTime.of(2026, 12, 14, 12, 0, 0, 0, zone).toInstant().toEpochMilli(), card.createdAt)
        }
}
