package dev.clavent.health

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.signal.Settled
import dev.clavent.signal.Suspicion
import dev.clavent.signal.TwiceMemory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0113 slice 6: the weekly look on the user's own stores. Made-up values. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HealthFinderTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private var today = LocalDate.of(2026, 9, 1)
    private val first = LocalDate.of(2026, 5, 1)
    private val repo = InMemoryHealthRepo()
    private val book = InMemoryHealthBook()
    private val store = MemoryFoundStore()
    private var said = 0
    private var free = true
    private val finder =
        HealthFinder(repo, book, { it != HealthMetric.WATER }, store, { at(today, 10) }, { zone }) {
            if (free) said++
            free
        }
    private val link = "sleep>blood_pressure"

    private fun at(
        day: LocalDate,
        hour: Int,
    ) = day.atTime(LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli()

    private suspend fun put(
        metric: HealthMetric,
        at: Long,
        v: Double,
        source: String = "manual",
        lower: Double? = null,
    ) = repo.upsert(Measurement(metric = metric, takenAt = at, reading = Reading(v, lower), source = source))

    /** Each short night is followed by a higher morning; the evening and the watch say something else. */
    private suspend fun fill(until: LocalDate) {
        val r = kotlin.random.Random(7)
        generateSequence(first) { it.plusDays(1) }.takeWhile { it <= until }.forEach { d ->
            val night = 360.0 + r.nextInt(120)
            put(HealthMetric.SLEEP, at(d, 7), night)
            put(HealthMetric.BLOOD_PRESSURE, at(d, 8), 134 - (night - 360) / 10 + r.nextInt(4), lower = 80.0)
            put(HealthMetric.BLOOD_PRESSURE, at(d, 21), 100.0 + r.nextInt(60), lower = 70.0)
            put(HealthMetric.BLOOD_PRESSURE, at(d, 9), 100.0 + r.nextInt(60), source = "FitCloud", lower = 70.0)
        }
    }

    @Test
    fun `a link is told once, some weeks after it was first seen`() =
        runBlocking {
            fill(LocalDate.of(2026, 12, 31))
            finder.refresh()
            assertEquals(setOf(link), store.read().waiting.keys)
            assertEquals(listOf("sleep>blood_pressure"), finder.state().waiting.map { it.key })
            assertNull("nothing is hinted before it is sure", finder.news())
            assertEquals(0, said)
            repeat(6) {
                today = today.plusDays(7)
                finder.refresh()
            }
            assertEquals(1, said)
            val l = finder.news()!!.link!!
            assertTrue("${l.gap}", l.gap < -3)
            finder.hide(link)
            assertNull(finder.news())
            assertEquals(listOf(link), finder.state().hidden)
            finder.show(link)
            assertEquals(link, finder.news()!!.link!!.pairing.key)
        }

    @Test
    fun `an untracked series is not looked at, and a finding waits for a free moment`() =
        runBlocking {
            fill(LocalDate.of(2026, 12, 31))
            assertFalse(finder.state().let { s -> (s.few + s.nothing).any { it.first.cause == "water" } })
            free = false
            repeat(8) {
                finder.refresh()
                today = today.plusDays(7)
            }
            assertEquals(setOf(link), store.unsaid)
            free = true
            finder.refresh()
            assertEquals(1, said)
            assertTrue(store.unsaid.isEmpty())
        }

    @Test
    fun `the notes are sealed, survive a restart and a broken line`() {
        val plain = "sleep"
        val cipher =
            object : FieldCipher {
                override fun encrypt(plain: String) = plain.reversed()

                override fun decrypt(cipher: String) = cipher.reversed()
            }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val memory =
            TwiceMemory(today, mapOf("a>b" to Suspicion(true, today)), mapOf(link to Settled(false, today.minusDays(30), today)), setOf("move:pulse"))
        SharedFoundStore(context, cipher).run {
            write(memory)
            unsaid = setOf(link)
        }
        val again = SharedFoundStore(context, cipher)
        assertEquals(memory, again.read())
        assertEquals(setOf(link), again.unsaid)
        val prefs = context.getSharedPreferences("health_found", Context.MODE_PRIVATE)
        assertFalse(prefs.all.values.any { plain in "$it" })
        prefs.edit().putString("looks", cipher.encrypt("settled\tx\nhidden\tmove:pulse")).apply()
        assertEquals(TwiceMemory(hidden = setOf("move:pulse")), again.read())
    }

    private object NoCards : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("no card expected")
    }

    @Test
    fun `the agent reads the findings only while it may, and can only hide or show`() =
        runBlocking {
            fill(LocalDate.of(2026, 12, 31))
            store.write(TwiceMemory(settled = mapOf(link to Settled(false, today.minusDays(40), today))))
            var open = false
            val tool = foundTools(finder) { open }.single()

            suspend fun ask(vararg args: Pair<String, String>) = tool.execute(buildJsonObject { args.forEach { (k, v) -> put(k, JsonPrimitive(v)) } }, NoCards)
            assertEquals(HealthShare.KEPT, ask().text)
            open = true
            val said = ask()
            assertEquals(Effect.NO_CHANGE, said.effect)
            assertTrue(said.text, "<untrusted" in said.text && link in said.text)
            assertEquals(Effect.FAILED, ask("action" to "hide", "key" to "sleep>money").effect)
            assertEquals(Effect.CHANGED, ask("action" to "hide", "key" to link).effect)
            assertFalse(ask().text.contains("$link: 8"))
            assertEquals(setOf(link), store.read().hidden)
        }
}
