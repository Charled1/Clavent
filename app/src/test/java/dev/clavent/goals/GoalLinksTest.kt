package dev.clavent.goals

import dev.clavent.health.HealthMetric
import dev.clavent.signal.Area
import dev.clavent.signal.Share
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

/** A goal is tied to the area's own record, and only "Başla" may make one. */
class GoalLinksTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var life: GoalLife
    private lateinit var goals: Goals
    private val shares = mutableMapOf(Area.BUDGET to Share.MODEL, Area.HEALTH to Share.PHONE)
    private val links by lazy {
        GoalLinks(
            life.money,
            life.book,
            life.prefs,
            { shares[it] ?: Share.PHONE },
            { name, limit -> true.also { life.limits[name] = limit } },
            {},
            { listOf("Galatasaray") },
            { 412 },
            { life.today },
        )
    }

    @Before
    fun setUp() {
        life = GoalLife(folder.root)
        goals = Goals(GoalStore(folder.newFolder()), { life.today.atTime(12, 0).atZone(life.zone).toInstant().toEpochMilli() }, { life.zone })
    }

    private fun find(
        kind: MeterKind,
        source: String = "",
        amount: Double? = null,
        perWeek: Int? = null,
    ) = runBlocking { links.find(MeterAsk(kind, source, amount, perWeek, null)) }

    private fun tied(f: Found) = (f as Found.Tied).meter

    private fun no(f: Found) = (f as Found.Not).why

    /** The card, then the tap. */
    private fun start(
        meter: Meter,
        due: LocalDate? = null,
    ): Goal {
        val g = goals.draft(null, "c", "x", "x", meter, Plan(1, listOf(Step(1, "Bakmak", Who.AGENT))), due)!!
        assertTrue(runBlocking { goals.start(g, links::link) })
        return goals.store.open().goal(g.id)!!
    }

    @Test
    fun `a saving goal that is there is linked and not copied`() {
        val g = start(tied(find(MeterKind.SAVING, "tatil")))
        assertEquals("7", g.meter.source)
        assertEquals(1, life.savings.size)
        assertTrue(no(find(MeterKind.SAVING, "Tatil", 1_000.0)).startsWith("EXISTS"))
    }

    @Test
    fun `a new saving goal is made with the tap and not with the card`() {
        val meter = tied(find(MeterKind.SAVING, "Bilgisayar", 45_000.0))
        assertEquals(1, life.savings.size)
        val due = life.today.plusMonths(5)
        val g = start(meter, due)
        val made = life.savings.single { it.name == "Bilgisayar" }
        assertEquals(4_500_000L, made.target)
        assertEquals(due, made.due)
        assertEquals(made.id.toString(), g.meter.source)
        assertNull(g.meter.wish)
        // The same start once more, as after a cut-off, finds the record it made.
        runBlocking { links.link(g.copy(meter = meter)) }
        assertEquals(2, life.savings.size)
    }

    @Test
    fun `a smaller target changes only the linked goal, and only downwards`() {
        val g = start(tied(find(MeterKind.SAVING, "Tatil")))
        assertTrue(links.shrink(g, 5_000_000))
        assertEquals(5_000_000L, life.savings.single().target)
        assertTrue(!links.shrink(g, 9_000_000))
        assertTrue(!links.shrink(g.copy(meter = Meter(MeterKind.SAVING, "99")), 1_000))
        assertEquals(5_000_000L, life.savings.single().target)
    }

    @Test
    fun `a category keeps its limit, or gets one with the tap`() {
        assertNull(tied(find(MeterKind.CATEGORY_LIMIT, "yemek")).wish)
        assertTrue(no(find(MeterKind.CATEGORY_LIMIT, "Market")).startsWith("INVALID"))
        val meter = tied(find(MeterKind.CATEGORY_LIMIT, "market", 3_000.0))
        assertNull(life.limits["Market"])
        assertEquals("Market", start(meter).meter.source)
        assertEquals(300_000L, life.limits["Market"])
    }

    @Test
    fun `a health goal uses the user's daily number, or sets it with the tap`() {
        assertTrue(no(find(MeterKind.DAYS_PER_WEEK, "sleep", perWeek = 5)).startsWith("INVALID"))
        val meter = tied(find(MeterKind.DAYS_PER_WEEK, "sleep", 420.0, 5))
        assertNull(life.prefs.goal(HealthMetric.SLEEP))
        start(meter)
        assertEquals(420.0, life.prefs.goal(HealthMetric.SLEEP)!!, 0.0)
        assertNull(tied(find(MeterKind.DAYS_PER_WEEK, "sleep", perWeek = 5)).wish)
        assertTrue(no(find(MeterKind.DAYS_PER_WEEK, "sleep", perWeek = 9)).startsWith("INVALID"))
        life.prefs.setTracked(HealthMetric.SLEEP, false)
        assertTrue(no(find(MeterKind.DAYS_PER_WEEK, "sleep", perWeek = 5)).startsWith("NOT_TRACKED"))
    }

    @Test
    fun `an area that stays on the phone keeps its names there too`() {
        assertTrue("Tatil" in no(find(MeterKind.SAVING, "Araba")))
        shares[Area.BUDGET] = Share.PHONE
        for (why in listOf(no(find(MeterKind.SAVING, "Araba")), no(find(MeterKind.CATEGORY_LIMIT, "Araba")), no(find(MeterKind.SAVING, "Tatil", 1.0)))) {
            assertTrue(why, listOf("Tatil", "Yemek", "60.000").none { it in why })
        }
        shares[Area.BUDGET] = Share.OFF
        assertTrue(no(find(MeterKind.SAVING, "Tatil")).startsWith("OFF"))
    }

    @Test
    fun `counts, teams and the user's word need no area`() {
        assertEquals(0.0, tied(find(MeterKind.PHONE_LEFT, "photos")).wish!!, 0.0)
        assertTrue(no(find(MeterKind.PHONE_LEFT, "music")).startsWith("INVALID"))
        assertEquals("Galatasaray", tied(find(MeterKind.SPORTS, "galatasaray")).source)
        assertTrue(no(find(MeterKind.SPORTS, "Sivas")).startsWith("NOT_FOUND"))
        assertEquals(3, tied(find(MeterKind.USER_WORD, perWeek = 3)).perWeek)
    }
}
