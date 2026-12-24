package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LearnedRuleTest {
    private val rsiAbove =
        Cond.IndicatorAbove(Ind.RSI, Timeframe.H1, 75.0)

    private fun rule(
        cond: Cond = rsiAbove,
        mode: RuleMode = RuleMode.WARN,
        id: String = "L1",
    ) = LearnedRule(id, "RSI 75 üstünde long", cond, mode, null, 0L)

    private fun ctx(
        atMs: Long = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli(),
        indicators: Map<Pair<Ind, Timeframe>, Double> = mapOf((Ind.RSI to Timeframe.H1) to 80.0),
    ) = ProposalContext("BTCUSDT", Side.LONG, "trend devamı", atMs, indicators)

    @Test fun `rsi above 75 long rule matches and warns`() {
        val (blocks, warnings) = LearnedRules.evaluate(listOf(rule()), ctx())
        assertTrue(blocks.isEmpty())
        assertEquals(listOf("L1"), warnings.map { it.rule })
    }

    @Test fun `block mode rule becomes a block finding`() {
        val (blocks, warnings) = LearnedRules.evaluate(listOf(rule(mode = RuleMode.BLOCK)), ctx())
        assertTrue(warnings.isEmpty())
        assertEquals(listOf("L1"), blocks.map { it.rule })
    }

    @Test fun `hour range crossing midnight matches 23 and 01 not 12`() {
        val rule = rule(cond = Cond.HourRange(23, 1))
        val at23 = Instant.parse("2026-11-26T20:00:00Z").toEpochMilli()
        val at01 = Instant.parse("2026-11-26T22:00:00Z").toEpochMilli()
        val at12 = Instant.parse("2026-11-26T09:00:00Z").toEpochMilli()
        assertEquals(1, LearnedRules.evaluate(listOf(rule), ctx(at23)).second.size)
        assertEquals(1, LearnedRules.evaluate(listOf(rule), ctx(at01)).second.size)
        assertTrue(LearnedRules.evaluate(listOf(rule), ctx(at12)).second.isEmpty())
    }

    @Test fun `unknown indicator or condition type is rejected by validate`() {
        assertTrue(
            LearnedRules.validate(
                """{"type":"IndicatorAbove","ind":"NOPE","tf":"H1","value":75.0}""",
            ).isFailure,
        )
        assertTrue(LearnedRules.validate("""{"type":"UnknownCondition"}""").isFailure)
    }

    @Test fun `unknown fields are rejected by validate`() {
        assertTrue(
            LearnedRules.validate(
                """{"type":"SideIs","side":"LONG","allow":true}""",
            ).isFailure,
        )
    }

    @Test fun `nested All and more than 4 conditions are rejected`() {
        val nested =
            """
            {"type":"All","conds":[
              {"type":"All","conds":[{"type":"SideIs","side":"LONG"}]}
            ]}
            """.trimIndent()
        val tooMany =
            """
            {"type":"All","conds":[
              {"type":"SideIs","side":"LONG"},
              {"type":"SymbolIn","symbols":["BTCUSDT"]},
              {"type":"SetupIn","setups":["trend devamı"]},
              {"type":"HourRange","fromHour":0,"toHour":23},
              {"type":"IndicatorBelow","ind":"RSI","tf":"H1","value":30.0}
            ]}
            """.trimIndent()
        assertTrue(LearnedRules.validate(nested).isFailure)
        assertTrue(LearnedRules.validate(tooMany).isFailure)
    }

    @Test fun `missing indicator in context means the rule does not match`() {
        val (blocks, warnings) = LearnedRules.evaluate(listOf(rule(id = "L3")), ctx(indicators = emptyMap()))
        assertTrue(blocks.isEmpty())
        assertEquals(listOf("L3"), warnings.map { it.rule })
        assertTrue(warnings.single().text.contains("değerlendirilemedi"))
    }

    @Test fun `All matches only when every child matches`() {
        val cond =
            Cond.All(
                listOf(
                    Cond.SideIs(Side.LONG),
                    Cond.SymbolIn(setOf("BTCUSDT")),
                ),
            )
        val (_, warnings) = LearnedRules.evaluate(listOf(rule(cond = cond)), ctx())
        assertEquals(1, warnings.size)
        val (_, noWarnings) = LearnedRules.evaluate(listOf(rule(cond = cond)), ctx().copy(side = Side.SHORT))
        assertTrue(noWarnings.isEmpty())
    }

    @Test fun `evaluate never removes or changes gate blocks`() {
        val input =
            GateInput(
                "LINKUSDT",
                Side.SHORT,
                10.36,
                10.50,
                9.95,
                null,
                Trend.DOWN,
                0.115,
                null,
                10.447,
                null,
                0.01,
            )
        val account = AccountState(19.4, 19.4, 0, 0, null, 0, 0, emptySet())
        val gateOnly = OrderGate.check(input, account, RuleSet(leverage = 10, r8bMinRr = 2.4))
        assertFalse(gateOnly.go)
        val (learnedBlocks, _) =
            LearnedRules.evaluate(
                listOf(rule(cond = Cond.SideIs(Side.SHORT), mode = RuleMode.BLOCK)),
                ctx().copy(symbol = "LINKUSDT", side = Side.SHORT),
            )
        val combined = OrderGate.check(input, account, RuleSet(leverage = 10, r8bMinRr = 2.4), learned = learnedBlocks)
        assertFalse(combined.go)
        assertTrue(combined.blocks.containsAll(gateOnly.blocks))
        assertTrue(combined.blocks.size >= gateOnly.blocks.size)
    }
}
