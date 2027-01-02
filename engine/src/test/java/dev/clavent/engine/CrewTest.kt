package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrewTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun lockSurvivesRestartAndCannotBeBypassedByJoiningAnArea() {
        val id = "kayitci"
        val before = store().state()
        assertNull(store().change(id) { it.copy(out = true) })
        assertEquals(CrewRefusal.STALE, store().control(id, CrewAction.RESTORE, before, false))

        fun apply(action: CrewAction) = store().control(id, action, store().state(), false)
        assertNull(apply(CrewAction.LOCK))
        assertNull(store().join(StartArea.BUDGET))
        assertTrue(store().state().card(id).out)
        assertEquals(CrewRefusal.LOCKED, apply(CrewAction.RESTORE))
        assertNull(apply(CrewAction.UNLOCK))
        assertNull(apply(CrewAction.RESTORE))
        assertEquals(CrewCard(), store().state().card(id))
        assertNull(apply(CrewAction.PAUSE))
        assertFalse(store().templates().any { it.id == id })
    }

    @Test fun undoCannotBypassRiskGuard() {
        val id = CrewStore.RISK
        store().change(id) { it.copy(out = true) }
        store().change(id) { it.copy(out = false) }
        assertEquals(CrewRefusal.RISK_GUARDS_OPEN_TRADES, store().control(id, CrewAction.RESTORE, store().state(), true))
    }

    private var clock = 1_000L

    private fun store() = CrewStore(tmp.root) { clock }

    @Test fun `thirty agents, each a card the engine accepts`() {
        assertEquals(30, Crew.all.size)
        assertEquals(30, Crew.all.map { it.id }.toSet().size)
        assertEquals(mapOf(CrewArea.CORE to 6, CrewArea.MONEY to 10, CrewArea.LIFE to 6, CrewArea.WORK to 6, CrewArea.PROACTIVE to 2), Crew.all.groupingBy { it.area }.eachCount())
        val check = SubagentTemplateStore(tmp.root)
        store().templates().forEach { assertNull(it.id, check.validationError(it)) }
        assertTrue("no id of a ready-made helper is taken", BuiltinSubagentTemplates.list.none { Crew.byId(it.id) != null })
    }

    @Test fun `no agent of the crew holds a tool that pays, orders or sends`() {
        val outward = listOf("send", "reply", "order", "pay", "transfer", "purchase", "checkout", "post")
        Crew.all.forEach { a -> a.tools.forEach { t -> assertTrue("${a.id} $t", outward.none { it in t.split('_') }) } }
    }

    @Test fun `a card taken out or resting does not reach the engine, and comes back by itself`() {
        val s = store()
        assertNull(s.change("spiker") { it.copy(out = true) })
        assertNull(s.change("koc") { it.copy(pausedUntil = 5_000) })
        assertEquals(28, s.templates().size)
        clock = 5_001
        assertEquals(29, store().templates().size)
        assertNull(s.change("spiker") { CrewCard() })
        assertEquals(30, store().templates().size)
    }

    @Test fun `the user's sentence becomes the job`() {
        val s = store()
        s.change("koc") { it.copy(job = "  Yalnız koşularımı planla ") }
        val card = s.templates().first { it.id == "koc" }
        assertEquals("Yalnız koşularımı planla", card.description)
        assertTrue(card.instructions.endsWith("Yalnız koşularımı planla"))
    }

    @Test fun `risk cannot rest while trading is on`() {
        val s = store()
        assertEquals(CrewRefusal.RISK_GUARDS_OPEN_TRADES, s.change("risk", futuresOn = true) { it.copy(pausedUntil = CrewCard.FOREVER) })
        assertEquals(CrewRefusal.RISK_GUARDS_OPEN_TRADES, s.change("risk", futuresOn = true) { it.copy(out = true) })
        assertNull(s.change("risk", futuresOn = true) { it.copy(model = "m", provider = "p") })
        assertNull(s.change("risk") { it.copy(out = true) })
        assertEquals(CrewRefusal.UNKNOWN, s.change("nobody") { it })
    }

    @Test fun `a broken file cannot silently reactivate agents`() {
        CrewStore.fileIn(tmp.root).apply { parentFile!!.mkdirs() }.writeText("{bad")
        assertTrue(store().templates().isEmpty())
        assertEquals(CrewRefusal.IO, store().change("fon") { it })
        assertEquals("{bad", CrewStore.fileIn(tmp.root).readText())
    }

    @Test fun `helpers run on their own model, but health and money stay with the parent's`() {
        val astra = DshRoute("openai", "astra")
        val routes = crewRoutes(CrewState(), astra, listOf("researcher"))
        assertEquals(astra, routes["yazar"])
        assertEquals(astra, routes["researcher"])
        Crew.all.filter { it.private }.forEach { assertFalse(it.id, it.id in routes) }
        assertTrue(Crew.all.filter { it.area == CrewArea.MONEY }.all { it.private })
        val own = CrewState(mapOf("fon" to CrewCard(provider = "x", model = "y")))
        assertEquals(DshRoute("x", "y"), crewRoutes(own, null)["fon"])
        assertTrue(crewRoutes(CrewState(), null).isEmpty())
    }

    @Test fun `the record knows whose work a tool is`() {
        assertEquals("kayitci", Crew.whoFor("mcp__phone__budget_add"))
        assertEquals("planlayici", Crew.whoFor("budget_outlook"))
        assertEquals("risk", Crew.whoFor("mcp__phone__futures_order"))
        assertEquals("hatirlatici", Crew.whoFor("health_med_add"))
        assertEquals("olcumcu", Crew.whoFor("health_record"))
        assertEquals("gececi", Crew.whoFor("memory_save"))
        assertNull(Crew.whoFor("bash"))
    }

    @Test fun `private records keep a turn off the backup model`() {
        assertTrue(PrivateRecords.isPrivate("mcp__phone__health_week"))
        assertTrue("an area's card shows its figures", PrivateRecords.isPrivate("area_card"))
        assertFalse(PrivateRecords.isPrivate("web_search"))
        val now = DshRoute("google", "a")
        val sister = DshRoute("google", "b")
        val other = DshRoute("anthropic", "c")
        assertEquals("the company that has the records may read on", listOf(sister), mayReadOn(now, listOf(other, sister), true))
        assertEquals(listOf(other, sister), mayReadOn(now, listOf(other, sister), false))
        assertEquals(FailoverDecision.Blocked(FailoverBlock.PRIVATE_DATA), decideFailover(FailoverFacts(FailoverReason.RATE_LIMIT, privateData = true)))
        assertEquals(FailoverDecision.Retry(FailoverReason.RATE_LIMIT), decideFailover(FailoverFacts(FailoverReason.RATE_LIMIT)))
    }

    @Test fun whatWasNotPickedWaitsAndComesInWhenItsAreaOpens() {
        val dir = java.nio.file.Files.createTempDirectory("crew").toFile()
        val store = CrewStore(dir)
        store.change("yazar") { it.copy(job = "kısa yaz") }
        store.start(setOf(StartArea.BUDGET, StartArea.HEALTH))
        var s = store.state()
        assertEquals(setOf("budget", "health"), s.areas)
        assertEquals(listOf(true, true, true, false, false, false), listOf("kayitci", "olcumcu", "hatirlatici", "risk", "gunkuran", "yayinci").map { s.works(it, 0) })
        assertEquals("kısa yaz", s.card("yazar").job)
        assertEquals(listOf(true, false), listOf(StartArea.BUDGET, StartArea.FUTURES).map(s::shows))
        store.join(StartArea.FUTURES)
        s = store.state()
        assertTrue(StartArea.FUTURES.crew.all { s.works(it, 0) } && s.shows(StartArea.FUTURES) && !s.works("yayinci", 0))
        assertTrue(StartArea.entries.flatMap { it.crew }.all { Crew.byId(it) != null })
        assertTrue("nobody asked: everything stands there", StartArea.entries.all(CrewState()::shows))
    }
}
