package dev.clavent.decision

import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.NavStep
import dev.clavent.navpaths.StepKind
import dev.clavent.navpaths.Target
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** D5: the decision model picks a saved route in the same request as D4 (plan 2026-11-27-nav-paths Task 3). */
class RouteChoiceTest {
    private class Fake(
        val pAction: Double = 0.9,
        val pAny: Double = 0.9,
        val choice: (List<String>) -> Map<String, Double> = { keys -> keys.associateWith { if (it == keys.first()) 0.9 else 0.1 / keys.size } },
    ) : Decider {
        val calls = mutableListOf<List<Question>>()
        val states = mutableListOf<JsonObject>()

        override suspend fun ask(
            state: JsonObject,
            questions: List<Question>,
        ): Map<String, Answer> {
            calls += questions
            states += state
            return questions.associate { q ->
                q.id to
                    when {
                        q is Choice -> ChoiceAnswer(choice(q.options.keys.toList()))
                        q.id == DecisionQuestions.ROUTE_ANY -> NoulAnswer(pAny)
                        else -> NoulAnswer(pAction)
                    }
            }
        }
    }

    private fun route(
        id: Long,
        pkg: String = "com.whatsapp",
    ) = NavPath(
        id,
        pkg,
        "open chat $id",
        listOf(NavStep(StepKind.TAP, pkg, Target("$pkg:id/a", "android.widget.TextView", "Chats")), NavStep(StepKind.TAP, pkg, Target(null, "android.widget.TextView", "Ali $id"))),
        1,
        1,
    )

    private fun hub(
        fake: Fake,
        c: DecisionConfig = DecisionConfig(enabled = true),
    ) = DecisionHub({ c }, { fake }, 1500)

    private val three = listOf(route(1), route(2), route(3))

    @Test
    fun `route and intent go in one request`() =
        runBlocking {
            val fake = Fake()
            val d = hub(fake).beforeTurn("open Ali", null, three)
            assertEquals(1, fake.calls.size)
            assertEquals(setOf(DecisionQuestions.ROUTE, DecisionQuestions.ROUTE_ANY, DecisionQuestions.INTENT), fake.calls.single().map { it.id }.toSet())
            assertEquals(1L, d.route?.id)
            assertTrue(fake.states.single().toString().contains("WhatsApp") || fake.states.single().toString().contains("com.whatsapp"))
        }

    @Test
    fun `no routes, no route question`() =
        runBlocking {
            val fake = Fake()
            hub(fake).beforeTurn("open Ali", null, emptyList())
            assertEquals(listOf(DecisionQuestions.INTENT), fake.calls.single().map { it.id })
        }

    @Test
    fun `route picked only above both thresholds`() =
        runBlocking {
            fun top(p: Double) = { keys: List<String> -> keys.associateWith { if (it == keys.first()) p else (1 - p) / (keys.size - 1) } }
            assertEquals(1L, hub(Fake(pAny = 0.7, choice = top(0.6))).beforeTurn("x", null, three).route?.id)
            assertNull(hub(Fake(pAny = 0.69, choice = top(0.9))).beforeTurn("x", null, three).route)
            assertNull(hub(Fake(pAny = 0.9, choice = top(0.59))).beforeTurn("x", null, three).route)
        }

    @Test
    fun `a picked route is never chat only`() =
        runBlocking {
            val d = hub(Fake(pAction = 0.05)).beforeTurn("x", null, three)
            assertEquals(1L, d.route?.id)
            assertFalse(d.chatOnly)
            assertTrue(hub(Fake(pAction = 0.05)).beforeTurn("x", null, emptyList()).chatOnly)
        }

    @Test
    fun `routes switch off asks nothing about routes`() =
        runBlocking {
            val fake = Fake()
            val d = hub(fake, DecisionConfig(enabled = true, routes = false)).beforeTurn("x", null, three)
            assertEquals(listOf(DecisionQuestions.INTENT), fake.calls.single().map { it.id })
            assertNull(d.route)
            val none = Fake()
            hub(none, DecisionConfig(enabled = true, routes = false, intent = false)).beforeTurn("x", null, three)
            assertTrue(none.calls.isEmpty())
        }

    @Test
    fun `at most 30 route options`() =
        runBlocking {
            val fake = Fake()
            hub(fake).beforeTurn("x", null, (1L..45L).map { route(it) })
            assertEquals(30, fake.calls.single().filterIsInstance<Choice>().single().options.size)
        }

    @Test
    fun `sensitive routes are never offered`() =
        runBlocking {
            val fake = Fake()
            val d = hub(fake).beforeTurn("x", null, listOf(route(7, "com.x8bit.bitwarden")))
            assertEquals(listOf(DecisionQuestions.INTENT), fake.calls.single().map { it.id })
            assertNull(d.route)
        }
}
