package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GateVerdictTest {
    @Test fun `parses the real tag soup from the device`() {
        val tags =
            listOf(
                "gate-R2",
                "R2-partially-right",
                "gate-L3",
                "L3-wrong-as-block",
                "gate-L5",
                "L5-right-as-warn",
                "H5-wrong",
                "planned-rr-1.52",
                "tight-stop",
                "btc-risk-off",
            )
        assertEquals(
            listOf(
                GateVerdict("R2", GateAction.NONE, GateVerdictKind.PARTIAL),
                GateVerdict("L3", GateAction.BLOCK, GateVerdictKind.WRONG),
                GateVerdict("L5", GateAction.WARN, GateVerdictKind.RIGHT),
                GateVerdict("H5", GateAction.NONE, GateVerdictKind.WRONG),
            ),
            GateVerdicts.parse(tags),
        )
    }

    @Test fun `gate marker without a verdict records nothing`() {
        assertTrue(GateVerdicts.parse(listOf("gate-R2", "tight-stop")).isEmpty())
    }

    @Test fun `action hints fill the missing action and explicit suffix wins`() {
        val hints = mapOf("R2" to GateAction.BLOCK, "L3" to GateAction.WARN)
        assertEquals(
            listOf(
                GateVerdict("R2", GateAction.BLOCK, GateVerdictKind.WRONG),
                GateVerdict("L3", GateAction.BLOCK, GateVerdictKind.WRONG),
            ),
            GateVerdicts.parse(listOf("R2-wrong", "L3-wrong-as-block"), hints),
        )
    }

    @Test fun `explicit verdicts win over tags for the same rule`() {
        val explicit = listOf(GateVerdict("L3", GateAction.WARN, GateVerdictKind.RIGHT))
        assertEquals(
            listOf(
                GateVerdict("L3", GateAction.WARN, GateVerdictKind.RIGHT),
                GateVerdict("R2", GateAction.NONE, GateVerdictKind.WRONG),
            ),
            GateVerdicts.merge(explicit, listOf("L3-wrong-as-block", "R2-wrong")),
        )
    }

    @Test fun `rule codes normalize and underscores are tolerated`() {
        assertEquals(
            listOf(
                GateVerdict("R7a", GateAction.WARN, GateVerdictKind.RIGHT),
                GateVerdict("R8b", GateAction.NONE, GateVerdictKind.PARTIAL),
            ),
            GateVerdicts.parse(listOf("r7A_right_as_warn", "R8B-partially_right")),
        )
        assertEquals("R7a", GateVerdicts.normalizeRule("r7A"))
        assertEquals(null, GateVerdicts.normalizeRule("planned-rr"))
    }

    @Test fun `backfill keeps structured verdicts and fills only empty ones`() {
        val now = 1_700_000_000_000L
        val tagged = Lesson("l1", "t1", Kind.PAPER, "BTCUSDT", "trend", "x", "y", listOf("L3-wrong-as-block"), now, "m")
        assertEquals(
            listOf(GateVerdict("L3", GateAction.BLOCK, GateVerdictKind.WRONG)),
            tagged.backfilledVerdicts().gateVerdicts,
        )
        val structured = tagged.copy(gateVerdicts = listOf(GateVerdict("L3", GateAction.WARN, GateVerdictKind.RIGHT)))
        assertEquals(structured, structured.backfilledVerdicts())
        assertEquals(structured.gateVerdicts, GateVerdicts.effective(structured))
        assertEquals(tagged.backfilledVerdicts().gateVerdicts, GateVerdicts.effective(tagged))
    }
}
