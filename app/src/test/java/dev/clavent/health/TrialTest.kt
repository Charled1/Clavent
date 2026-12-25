package dev.clavent.health

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** ADR-0113 slice 7: the coin, the days, the end and what may be said. Made-up values. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TrialTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val first = LocalDate.of(2026, 3, 2)
    private var now = at(first, 12)
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()
    private val store = MemoryTrialStore()
    private var weekAsks = false
    private var changes = 0
    private val desk = TrialDesk(repo, prefs, store, { now }, zone, { weekAsks }, { true })
    private val tool = trialTools(desk, prefs) { changes++ }.single()

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int = 0,
    ) = day.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private object NoCards : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("no card expected")
    }

    private suspend fun cuff(
        day: LocalDate,
        high: Double,
        low: Double = 80.0,
        hour: Int = 9,
        source: String = "manual",
    ) = repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at(day, hour), reading = Reading(high, low), source = source))

    private suspend fun call(json: String) = tool.execute(Json.parseToJsonElement(json) as JsonObject, NoCards)

    private fun begin(s: TrialSetup = TrialSetup()): Trial {
        desk.draft(s)
        return desk.start()!!
    }

    /** Every morning is measured; the ones after a changed day are [effect] higher. */
    private suspend fun live(
        t: Trial,
        effect: Double,
        spread: Double = 3.0,
        seed: Int = 5,
    ) {
        val r = Random(seed).asJavaRandom()
        for (d in 0L until t.days) {
            val day = t.first.plusDays(d)
            cuff(day.plusDays(1), 132 + (if (t.on(day)) effect else 0.0) + spread * r.nextGaussian())
        }
    }

    // -- the numbers -----------------------------------------------------------------------------------------------

    /** Days that resemble the day before by a third, as blood pressure does. */
    private fun days(
        r: java.util.Random,
        n: Int,
    ): List<Double> {
        var x = r.nextGaussian()
        return List(n) {
            x = 0.35 * x + sqrt(1 - 0.35 * 0.35) * r.nextGaussian()
            x * 6
        }
    }

    private fun judge(
        order: List<Boolean>,
        days: List<Double>,
        effect: Double = 0.0,
        looked: Int = 1,
    ) = TrialMath.judge(order.mapIndexed { i, on -> on to days.subList(i * 7, i * 7 + 7).map { it + if (on) effect else 0.0 } }, TrialOutcome.PRESSURE, looked = looked).verdict

    @Test
    fun `a habit that does nothing is rarely praised`() {
        val r = Random(11)
        val j = r.asJavaRandom()
        for (weeks in TrialSetup.WEEKS) {
            val found = (1..2_000).count { judge(Trial.order(weeks, r::nextBoolean), days(j, weeks * 7)) == TrialVerdict.HELPED }
            assertTrue("$weeks weeks: $found of 2000", found <= 120)
        }
        // Four weeks, and four more only when the first four could not say anything.
        val longer =
            (1..2_000).count {
                val order = Trial.order(4, r::nextBoolean) + Trial.order(4, r::nextBoolean)
                val d = days(j, 56)
                val one = judge(order.take(4), d.take(28))
                one == TrialVerdict.HELPED || one == TrialVerdict.UNSURE && judge(order, d, looked = 2) == TrialVerdict.HELPED
            }
        assertTrue("extended: $longer of 2000", longer <= 120)
    }

    @Test
    fun `a large effect is found and its direction is right`() {
        val r = Random(3)
        val j = r.asJavaRandom()
        val verdicts = List(500) { judge(Trial.order(8, r::nextBoolean), days(j, 56), effect = -12.0) }
        assertTrue("${verdicts.count { it == TrialVerdict.HELPED }}", verdicts.count { it == TrialVerdict.HELPED } > 450)
        assertEquals(0, verdicts.count { it == TrialVerdict.WORSE })
        assertEquals(TrialVerdict.WORSE, judge(Trial.order(4) { true }, days(j, 28).map { it / 4 }, effect = 10.0))
        assertEquals("the same on both sides", TrialVerdict.SAME, judge(Trial.order(4) { true }, days(j, 28).map { it / 6 }))
    }

    @Test
    fun `an empty week or a habit not kept says nothing`() {
        val full = listOf<Double?>(130.0, 131.0, 129.0, 130.5, 129.5, 130.0, 131.0)
        val low = full.map { it!! - 15 }
        val thin = low.mapIndexed { i, v -> v.takeIf { i < 3 } }
        val few = TrialMath.judge(listOf(false to full, true to low, true to thin, false to full), TrialOutcome.PRESSURE)
        assertEquals(TrialVerdict.UNSURE to TrialGap.FEW_DAYS, few.verdict to few.gap)
        val weeks = listOf(false to full, true to low, true to low, false to full)
        assertEquals(TrialVerdict.HELPED, TrialMath.judge(weeks, TrialOutcome.PRESSURE, done = 0.8).verdict)
        val not = TrialMath.judge(weeks, TrialOutcome.PRESSURE, done = 0.4)
        assertEquals(TrialVerdict.UNSURE to TrialGap.NOT_DONE, not.verdict to not.gap)
        assertEquals("more sleep is better", TrialVerdict.WORSE, TrialMath.judge(weeks.map { (on, l) -> on to l.map { v -> v!! * 3 } }, TrialOutcome.SLEEP).verdict)
    }

    @Test
    fun `a longer trial promises more`() {
        val reach = TrialSetup.WEEKS.map { TrialMath.reach(it, 6.0) }
        assertEquals(reach.sortedDescending(), reach)
        assertTrue("$reach", reach[1] in 5.0..9.0)
    }

    @Test
    fun `old and new weeks take turns`() {
        assertEquals(listOf(true, false, false, true), Trial.order(4) { true })
        assertEquals(listOf(false, true, true, false), Trial.order(4) { false })
        TrialSetup.WEEKS.forEach { n ->
            repeat(20) { assertEquals(n / 2, Trial.order(n, Random(it)::nextBoolean).also { o -> assertEquals(n, o.size) }.count { on -> on }) }
        }
    }

    // -- one trial -------------------------------------------------------------------------------------------------

    @Test
    fun `it runs, hints at nothing and ends with a verdict`() =
        runBlocking {
            val t = begin()
            assertEquals("its part of today is still ahead", first, t.first)
            assertEquals(28, t.days)
            live(t, effect = -12.0)
            now = at(first.plusDays(20), 12)
            val mid = desk.state()
            assertNull("no interim result", mid.running!!.result)
            assertEquals(21, mid.running!!.day)
            assertFalse(call("""{"action":"status"}""").text.contains("132"))
            assertEquals(LocalDate.of(2026, 3, 30), t.lastMeasured)
            now = at(t.lastMeasured, 22)
            assertNotNull("the last morning still counts", desk.state().running)
            now = at(t.lastMeasured.plusDays(1), 9)
            val over = desk.state()
            assertNull(over.running)
            assertEquals(TrialVerdict.HELPED, over.past.single().result!!.verdict)
            assertEquals(TrialAsk.Result, desk.look())
            assertTrue(call("""{"action":"status"}""").text.contains("finished; the result is on Health"))
            desk.seen()
            assertNull(desk.look())
            assertNull(desk.nextWake())
        }

    @Test
    fun `the watch and the other half of the day are not in it`() =
        runBlocking {
            val t = begin()
            live(t, effect = 0.0, spread = 1.0)
            for (d in 0L..28) {
                val on = d > 0 && t.on(first.plusDays(d - 1))
                cuff(first.plusDays(d), if (on) 90.0 else 150.0, source = "FitCloud", hour = 10)
                cuff(first.plusDays(d), if (on) 90.0 else 150.0, hour = 21)
            }
            now = at(t.lastMeasured.plusDays(1), 9)
            assertEquals(TrialVerdict.SAME, desk.state().past.single().result!!.verdict)
        }

    @Test
    fun `started after its hour it begins tomorrow and only one runs`() =
        runBlocking {
            now = at(first, 23)
            assertEquals(first.plusDays(1), begin().first)
            assertTrue(desk.draft(TrialSetup(TrialTopic.WALK)))
            assertNull("one at a time", desk.start())
            assertEquals("the running one is untouched", TrialTopic.BEDTIME, desk.running()!!.setup.topic)
            assertNotNull("the draft waits", store.read().draft)
        }

    @Test
    fun `an untracked measurement starts nothing`() {
        prefs.setTracked(HealthMetric.BLOOD_PRESSURE, false)
        desk.draft(TrialSetup())
        assertNull(desk.start())
    }

    @Test
    fun `two readings past the limit end it`() =
        runBlocking {
            begin()
            cuff(first.plusDays(1), 185.0, 100.0)
            now = at(first.plusDays(1), 12)
            assertNotNull(desk.state().running)
            cuff(first.plusDays(2), 186.0, 100.0)
            now = at(first.plusDays(2), 12)
            assertNull("no more questions", desk.look())
            val s = desk.state()
            assertNull(s.running)
            assertEquals(TrialEnd.DANGER, s.past.single().trial.end)
            assertNull(s.past.single().result)
        }

    @Test
    fun `a week off repeats the broken week, twice at most`() {
        val t = begin()
        now = at(first.plusDays(10), 12)
        assertTrue(desk.rest())
        val r = store.read().trials.single()
        assertEquals(t.first, r.starts[0])
        assertEquals(first.plusDays(17), r.starts[1])
        assertEquals(r.starts[1].plusDays(7), r.starts[2])
        assertNull("resting", r.number(first.plusDays(12)))
        assertFalse("already resting", desk.rest())
        now = at(first.plusDays(18), 12)
        assertTrue(desk.rest())
        now = at(first.plusDays(26), 12)
        assertFalse(desk.rest())
    }

    @Test
    fun `four more weeks, once, and only for one that could not tell`() =
        runBlocking {
            val t = begin()
            assertFalse("still running", desk.extend())
            now = at(t.lastMeasured.plusDays(1), 9)
            assertTrue(desk.extend())
            val long = desk.running()!!
            assertEquals(8, long.order.size)
            assertEquals(t.starts, long.starts.take(4))
            now = at(long.lastMeasured.plusDays(1), 9)
            assertFalse(desk.extend())
        }

    @Test
    fun `it says the day's part, then asks for the cuff and whether it was kept`() =
        runBlocking {
            begin()
            assertNull(desk.look())
            assertEquals(at(first, 21), desk.nextWake())
            now = at(first, 22, 30)
            assertEquals(TrialAsk.Cue(TrialSetup(), true, 1), desk.look())
            now = at(first.plusDays(1), 7)
            assertNull("not before eight", desk.look())
            now = at(first.plusDays(1), 8)
            assertEquals(TrialAsk.Check(TrialSetup(), true, first, 2), desk.look())
            weekAsks = true
            assertEquals("the measuring week asks itself", TrialAsk.Check(TrialSetup(), false, first, 2), desk.look())
            weekAsks = false
            desk.answer(first, true)
            cuff(first.plusDays(1), 130.0, hour = 8)
            assertNull(desk.look())
            assertEquals(mapOf(first to true), store.read().trials.single().done)
            // The second week is as before: it is said once, on its first day.
            now = at(first.plusDays(7), 22, 30)
            assertEquals(TrialAsk.Cue(TrialSetup(), false, 8), desk.look())
            now = at(first.plusDays(8), 22, 30)
            assertNull(desk.look())
            desk.answer(first.plusDays(8), true)
            assertEquals("a usual day has nothing to keep", 1, store.read().trials.single().done.size)
        }

    @Test
    fun `it is still there after a restart, sealed`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cipher =
            object : FieldCipher {
                override fun encrypt(plain: String) = plain.reversed()

                override fun decrypt(cipher: String) = cipher.reversed()
            }
        val t =
            Trial(
                TrialSetup(TrialTopic.WATER, 2_500, 2, TrialOutcome.PRESSURE, true),
                listOf(true, false),
                listOf(first, first.plusDays(14)),
                mapOf(first to false, first.plusDays(1) to true),
                TrialEnd.DANGER,
                true,
                true,
                1,
            )
        val m = TrialMemory(TrialSetup(TrialTopic.COFFEE), true, listOf(Trial(TrialSetup(), List(4) { it % 2 == 0 }, List(4) { first.plusDays(7L * it) }), t))
        SharedTrialStore(context, cipher).write(m)
        assertEquals(m, SharedTrialStore(context, cipher).read())
        val prefs = context.getSharedPreferences("health_trials", 0)
        assertFalse(prefs.all.values.any { "WATER" in it.toString() })
        prefs.edit().putString("all", cipher.encrypt("draft\ttrue\tMEDICINE\t1\t4\tPRESSURE\tfalse\nrubbish")).commit()
        assertEquals("nothing outside the list comes back", TrialMemory(), SharedTrialStore(context, cipher).read())
    }

    // -- the agent -------------------------------------------------------------------------------------------------

    @Test
    fun `the agent drafts and never starts`() =
        runBlocking {
            val r = call("""{"action":"propose","topic":"evening_walk","value":"45","weeks":8,"evening":true}""")
            assertEquals(Effect.CHANGED, r.effect)
            assertEquals(TrialMemory(TrialSetup(TrialTopic.WALK, 45, 8, TrialOutcome.PRESSURE, true), fresh = true), store.read())
            assertEquals(1, changes)
            assertEquals(Effect.FAILED, call("""{"action":"start"}""").effect)
            assertNull(desk.running())
            assertEquals(Effect.CHANGED, call("""{"action":"withdraw"}""").effect)
            assertNull(store.read().draft)
            assertEquals(Effect.NO_CHANGE, call("""{"action":"stop"}""").effect)
        }

    @Test
    fun `medicines, salt and free text have no place in it`() =
        runBlocking {
            listOf("medicine", "salt", "fasting", "supplement", "Coversyl 5 mg", "").forEach { topic ->
                assertEquals(topic, Effect.FAILED, call("""{"action":"propose","topic":"$topic","value":"1"}""").effect)
            }
            assertEquals(Effect.FAILED, call("""{"action":"propose","topic":"bedtime","value":"03:00"}""").effect)
            assertEquals(Effect.FAILED, call("""{"action":"propose","topic":"water","value":"6000"}""").effect)
            assertEquals(Effect.FAILED, call("""{"action":"propose","topic":"bedtime","value":"23:30","weeks":1}""").effect)
            assertEquals(Effect.FAILED, call("""{"action":"propose","topic":"bedtime","measure":"glucose"}""").effect)
            assertEquals(TrialMemory(), store.read())
            assertEquals(0, changes)
        }

    @Test
    fun `no measuring week is offered beside a trial`() =
        runBlocking {
            var busy = true
            val week = WeekDesk(repo, prefs, MemoryWeekStore(WeekMemory(start = first.minusDays(60), seen = true)), { now }, zone, { busy })
            assertNull(week.look())
            busy = false
            assertEquals(WeekAsk.Offer, week.look())
        }
}
