package dev.clavent.engine

import org.junit.Assert.*
import org.junit.Test

class RouteAdviceTest {
    val main = DshRoute("same", "main")
    val light = DshRoute("same", "light")

    private fun pick(
        text: String,
        fixed: Boolean = false,
        privateData: Boolean = false,
        levels: List<String> = listOf("low", "high"),
    ) = RouteAdvice.choose(text, main, light, fixed, privateData, { if (it.model == "main") 2.0 else 1.0 }, { true }, { true }, { levels })

    @Test fun simpleAndDifficultWorkRespectPinsAndPermissions() {
        assertEquals(light.copy(effort = "low"), pick("translate hello").route)
        assertEquals(main.copy(effort = "high"), pick("compare two reports").route)
        assertEquals(main, pick("translate hello", fixed = true).route)
        assertEquals(main.model, pick("translate hello", privateData = true).route.model)
        assertNull(pick("compare reports", levels = emptyList()).route.effort)
        assertEquals(CostRange(3.5, 7.0), RouteAdvice.estimate(2.0, listOf(1.0, .5), 1))
        assertNull(RouteAdvice.estimate(2.0, listOf(null), 1))
    }

    @Test fun privateReadCannotBeAutomaticallyForwarded() {
        assertTrue(PrivateRecords.isPrivate("memory_list"))
        assertEquals(listOf(light), mayReadOn(main, listOf(light, DshRoute("other", "m")), true))
        assertEquals(FailoverDecision.Blocked(FailoverBlock.TOOL_ALREADY_RAN), decideFailover(FailoverFacts(FailoverReason.OVERLOADED, toolAlreadyRan = true)))
    }
}
