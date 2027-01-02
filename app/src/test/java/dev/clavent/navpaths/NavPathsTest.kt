package dev.clavent.navpaths

import dev.clavent.decision.DecisionConfig
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The facade the chat uses: record per turn, offer, replay, keep the store tidy (plan Task 5, Review Focus 4, 5). */
class NavPathsTest {
    private class MemStore : NavPathStore {
        val rows = mutableListOf<NavPath>()
        private var next = 1L

        override suspend fun all() = rows.sortedByDescending { it.lastUsedAt }

        override suspend fun upsert(p: NavPath): Long {
            if (p.id == 0L) {
                val id = next++
                rows += p.copy(id = id)
                return id
            }
            rows.replaceAll { if (it.id == p.id) p else it }
            return p.id
        }

        override suspend fun delete(id: Long) {
            rows.removeAll { it.id == id }
        }

        override suspend fun deleteAll() = rows.clear()
    }

    private val wa = "com.whatsapp"
    private val store = MemStore()
    private var clock = 1000L
    private var config = DecisionConfig(enabled = true)
    private val nav = NavPaths({ store }, { config }, { null }, now = { clock })

    @Test fun demonstrationOnlyKeepsExplicitSafeControlsWhileArmed() {
        var time = 0L
        val demo = Demonstration { time }
        demo.click(wa, "$wa:id/before", false)
        demo.begin(wa)
        demo.click("another", "another:id/open", false)
        demo.click(wa, "$wa:id/password", false)
        demo.click(wa, "$wa:id/private", true)
        demo.click(wa, "$wa:id/history", false)
        assertTrue(demo.stop().single().contains(":id/history"))
        demo.click(wa, "$wa:id/after", false)
        assertTrue(demo.stop().isEmpty())
        demo.begin(wa)
        time = 60_000_000_000L
        assertTrue(!demo.accepts(wa))
    }

    @Test fun changedRouteRequiresConfirmationAndKeepsTheNewTarget() =
        runBlocking {
            recordTurn("history", "open", "old")
            nav.endTurn(true)
            nav.setState(store.rows.single().id, RouteState.SUSPENDED)
            recordTurn("history", "open", "new")
            nav.endTurn(true)
            assertTrue(nav.candidates("history").isEmpty())
            val correction = nav.list().single { "new" in it.labels() }
            nav.setState(correction.id, RouteState.ACTIVE)
            assertEquals(correction.id, nav.candidates("history").single().id)
        }

    @Test fun twoPathsShareOneScreenAndClearingMapKeepsTheRoutes() =
        runBlocking {
            for (start in listOf("left", "right")) {
                val steps = listOf(start, "shared").map { NavStep(StepKind.TAP, wa, screen = it) }
                store.upsert(NavPath(pkg = wa, request = start, steps = steps, createdAt = clock, lastUsedAt = clock))
            }
            val map = screenMap(nav.list(), wa)
            assertEquals(3, map.screens.size)
            assertEquals(2, map.edges.size)
            nav.deleteMap(wa)
            assertTrue(screenMap(nav.list(), wa).screens.isEmpty())
            assertEquals(2, nav.list().size)
        }

    @Test fun sameRequestStaysScopedToEachPackageAndVersion() =
        runBlocking {
            val versions = mutableMapOf(wa to 1L, "org.example.app" to 2L)
            val routes = NavPaths({ store }, { config }, { null }, now = { clock }, versionOf = versions::get)
            for (pkg in versions.keys) {
                routes.beginTurn("open history")
                for (label in listOf("open", "history")) {
                    routes.recorder.onCall("screen_tap", noArgs, ToolResult("ok", Effect.CHANGED), false, false, pkg to node(label), pkg)
                }
                routes.endTurn(true)
            }
            val both = routes.candidates("open history")
            assertEquals(versions.keys, both.map { it.pkg }.toSet())
            assertTrue(both.all { path -> path.steps.all { it.pkg == path.pkg && it.packageVersion == versions[path.pkg] } })
            versions[wa] = 3L
            assertEquals("org.example.app", routes.candidates("open history").single().pkg)
            versions.clear()
            assertTrue(routes.candidates("open history").isEmpty())
        }

    private fun node(label: String) = UiNode(TV, label, null, viewId = null, left = 0, top = 0, right = 1, bottom = 1)

    private val noArgs = JsonObject(emptyMap())

    private fun recordTurn(
        request: String,
        vararg labels: String,
    ) {
        nav.beginTurn(request)
        labels.forEach { nav.recorder.onCall("screen_tap", noArgs, ToolResult("ok", Effect.CHANGED), false, false, wa to node(it), wa) }
    }

    private fun route(
        id: Long,
        pkg: String = wa,
        at: Long = 1,
    ) = NavPath(id, pkg, "r$id", listOf(NavStep(StepKind.TAP, pkg, Target(null, TV, "a")), NavStep(StepKind.TAP, pkg, Target(null, TV, "b$id"))), at, at)

    @Test
    fun `a successful turn saves its route once`() =
        runBlocking {
            recordTurn("open Ali", "Chats", "Ali")
            nav.endTurn(true)
            assertEquals(1, store.rows.size)
            clock = 2000
            recordTurn("Ali'nin sohbetini aç", "Chats", "Ali")
            nav.endTurn(true)
            assertEquals(1, store.rows.size)
            assertEquals("Ali'nin sohbetini aç", store.rows.single().request)
            assertEquals(2000L, store.rows.single().lastUsedAt)
        }

    @Test
    fun `the 201st route evicts the least recently used`() =
        runBlocking {
            (1L..200L).forEach { store.upsert(route(0).copy(steps = route(it).steps, lastUsedAt = 10 + it)) }
            store.rows.first().let { assertEquals(11L, it.lastUsedAt) }
            clock = 5000
            recordTurn("new", "Settings", "Wi-Fi")
            nav.endTurn(true)
            assertEquals(200, store.rows.size)
            assertTrue(store.rows.none { it.lastUsedAt == 11L })
            assertTrue(store.rows.any { it.request == "new" })
        }

    private fun saved(
        request: String,
        vararg labels: String,
    ) = NavPath(0, wa, request, labels.map { NavStep(StepKind.TAP, wa, Target(null, TV, it)) }, 1, 1)

    /** User 2026-12-22: the route of another calculation was replayed. */
    @Test
    fun `a route is offered only when what it was asked for is asked again`() =
        runBlocking {
            store.upsert(saved("Ali'nin sohbetini aç", "Sohbetler", "Ali"))
            assertEquals(1, nav.candidates("ALİ'ye bir bak").size)
            assertTrue(nav.candidates("Veli'nin sohbetini aç").isEmpty())
        }

    @Test
    fun `names the user never said do not hold a route back`() =
        runBlocking {
            store.upsert(saved("android sürümünü söyle", "Telefon hakkında"))
            assertEquals(1, nav.candidates("hangi android var").size)
        }

    @Test
    fun `a route saved with number keys before this rule is never offered`() =
        runBlocking {
            store.upsert(saved("125 bölü 5 hesapla", "temizle", "1", "2", "5", "bölme", "5", "eşittir"))
            assertTrue(nav.candidates("125 bölü 5 hesapla").isEmpty())
        }

    @Test
    fun `sensitive routes are never offered`() =
        runBlocking {
            store.upsert(route(0, "com.ykb.android"))
            store.upsert(route(0))
            assertEquals(listOf(wa), nav.candidates("x").map { it.pkg })
        }

    @Test
    fun `switch off - no recording, no candidates`() =
        runBlocking {
            store.upsert(route(0))
            config = DecisionConfig(enabled = true, routes = false)
            recordTurn("open Ali", "Chats", "Ali")
            nav.endTurn(true)
            assertEquals(1, store.rows.size)
            assertTrue(nav.candidates("x").isEmpty())
            config = DecisionConfig(enabled = false)
            assertTrue(nav.candidates("x").isEmpty())
        }

    @Test
    fun `cancelled replay sends nothing and saves nothing`() =
        runBlocking {
            val id = store.upsert(route(0))
            val entered = CompletableDeferred<Unit>()
            nav.attach(
                NavReplayer(
                    read = { ScreenView(wa, listOf(node("a"), node("b0")), listOf("e1", "e2")) },
                    call = { _, _ ->
                        entered.complete(Unit)
                        awaitCancellation()
                    },
                    needsApproval = { false },
                ),
            )
            nav.beginTurn("open")
            val job = async { nav.replay(store.rows.single()) }
            withTimeout(5000) { entered.await() }
            job.cancel()
            var cancelled = false
            try {
                job.await()
            } catch (e: CancellationException) {
                cancelled = true
            }
            yield()
            assertTrue(cancelled)
            nav.endTurn(false)
            assertEquals(listOf(id), store.rows.map { it.id })
            assertEquals(0, store.rows.single().uses)
        }

    @Test
    fun `replay marks the route used`() =
        runBlocking {
            store.upsert(route(0))
            val view = ScreenView(wa, listOf(node("a"), node("b0")), listOf("e1", "e2"))
            nav.attach(NavReplayer(read = { view }, call = { _, _ -> ToolResult("ok", Effect.CHANGED) }, needsApproval = { false }))
            clock = 9000
            val o = nav.replay(store.rows.single())!!
            assertEquals(2, o.done)
            assertEquals(1, store.rows.single().uses)
            assertEquals(9000L, store.rows.single().lastUsedAt)
            nav.attach(NavReplayer(read = { ScreenView(wa, emptyList(), emptyList()) }, call = { _, _ -> ToolResult("ok", Effect.CHANGED) }))
            clock = 12000
            assertEquals(0, nav.replay(store.rows.single())!!.done)
            assertEquals(1, store.rows.single().uses)
            assertEquals(9000L, store.rows.single().lastUsedAt)
        }

    private companion object {
        const val TV = "android.widget.TextView"
    }
}

/** E9 (spec 2026-11-28-skill-lifecycle-design, "Yollar"): trial → active / suspended. */
class RouteLifecycleTest {
    private class MemStore : NavPathStore {
        val rows = mutableListOf<NavPath>()
        private var next = 1L

        override suspend fun all() = rows.sortedByDescending { it.lastUsedAt }

        override suspend fun upsert(p: NavPath): Long {
            if (p.id == 0L) {
                val id = next++
                rows += p.copy(id = id)
                return id
            }
            rows.replaceAll { if (it.id == p.id) p else it }
            return p.id
        }

        override suspend fun delete(id: Long) {
            rows.removeAll { it.id == id }
        }

        override suspend fun deleteAll() = rows.clear()
    }

    private val wa = "com.whatsapp"
    private val tv = "android.widget.TextView"
    private val store = MemStore()
    private val nav = NavPaths({ store }, { DecisionConfig(enabled = true) }, { null }, now = { 1000L })
    private val noArgs = JsonObject(emptyMap())

    private fun node(label: String) = UiNode(tv, label, null, viewId = null, left = 0, top = 0, right = 1, bottom = 1)

    private fun recordTurn(vararg labels: String) {
        nav.beginTurn("open")
        labels.forEach { nav.recorder.onCall("screen_tap", noArgs, ToolResult("ok", Effect.CHANGED), false, false, wa to node(it), wa) }
    }

    private fun replayer(view: ScreenView) = NavReplayer(read = { view }, call = { _, _ -> ToolResult("ok", Effect.CHANGED) }, needsApproval = { false })

    private val good = ScreenView(wa, listOf(node("Chats"), node("Ali")), listOf("e1", "e2"))

    @Test
    fun `a new route starts on trial and is still offered`() =
        runBlocking {
            recordTurn("Chats", "Ali")
            nav.endTurn(true)
            assertEquals(RouteState.TRIAL, store.rows.single().state)
            assertEquals(1, nav.candidates("x").size)
        }

    @Test
    fun `a full replay makes it active and a different screen suspends it`() =
        runBlocking {
            recordTurn("Chats", "Ali")
            nav.endTurn(true)
            nav.attach(replayer(good))
            nav.replay(store.rows.single())
            assertEquals(RouteState.ACTIVE, store.rows.single().state)
            nav.attach(replayer(ScreenView(wa, emptyList(), emptyList())))
            nav.replay(store.rows.single())
            assertEquals(RouteState.SUSPENDED, store.rows.single().state)
            assertTrue(nav.candidates("x").isEmpty())
        }

    @Test
    fun `a replay stopped for approval does not suspend`() =
        runBlocking {
            recordTurn("Chats", "Ali")
            nav.endTurn(true)
            nav.attach(NavReplayer(read = { good }, call = { _, _ -> ToolResult("ok", Effect.CHANGED) }, needsApproval = { true }))
            nav.replay(store.rows.single())
            assertEquals(RouteState.TRIAL, store.rows.single().state)
        }

    @Test
    fun `a suspended route recorded again goes back to trial, and the user can set a state`() =
        runBlocking {
            recordTurn("Chats", "Ali")
            nav.endTurn(true)
            val id = store.rows.single().id
            nav.setState(id, RouteState.SUSPENDED)
            recordTurn("Chats", "Ali")
            nav.endTurn(true)
            assertEquals(RouteState.TRIAL, store.rows.single().state)
            nav.setState(id, RouteState.ACTIVE)
            assertEquals(RouteState.ACTIVE, store.rows.single().state)
        }
}
