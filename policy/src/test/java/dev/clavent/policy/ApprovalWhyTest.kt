package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stitch 34: the "why was this asked" lines and the per-mode outcomes, from the same policy pieces. */
class ApprovalWhyTest {
    private fun row(
        model: ApprovalWhy.Model,
        mode: ApprovalWhy.Mode,
    ): ApprovalWhy.ModeRow = model.rows.first { it.mode == mode }

    @Test fun `outward message asks in ask and autonomous, runs silent in full approval`() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = "notif_reply",
                    kind = ApprovalKind.MESSAGE,
                    outward = true,
                    appLabel = "WhatsApp",
                    appLevel = AccessLevel.ASK,
                ),
            )
        assertEquals(
            listOf(ApprovalWhy.Fact.EFFECT, ApprovalWhy.Fact.APP_SETTING, ApprovalWhy.Fact.MODE),
            model.lines.map { it.fact },
        )
        assertTrue(model.lines[0].outward)
        assertEquals(ApprovalKind.MESSAGE, model.lines[0].kind)
        assertEquals("WhatsApp", model.lines[1].appLabel)
        assertEquals(AccessLevel.ASK, model.lines[1].level)
        assertEquals(0, model.lines[2].modeIndex)
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.ASK).outcome)
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.AUTONOMOUS).outcome)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(model, ApprovalWhy.Mode.FULL).outcome)
        assertEquals(ApprovalWhy.Outcome.QUIET, row(model, ApprovalWhy.Mode.QUIET_WINDOW).outcome)
        assertTrue(row(model, ApprovalWhy.Mode.ASK).current)
        assertFalse(row(model, ApprovalWhy.Mode.QUIET_WINDOW).current)
    }

    @Test fun `bare tool names are read through the mcp prefix`() {
        val plain =
            ApprovalWhy.model(
                ApprovalWhy.Ask(tool = "screen_tap", kind = ApprovalKind.SCREEN),
            )
        val prefixed =
            ApprovalWhy.model(
                ApprovalWhy.Ask(tool = "mcp__phone__screen_tap", kind = ApprovalKind.SCREEN),
            )
        assertEquals(plain, prefixed)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(prefixed, ApprovalWhy.Mode.AUTONOMOUS).outcome)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(prefixed, ApprovalWhy.Mode.FULL).outcome)
        assertEquals(ApprovalWhy.Outcome.QUIET, row(prefixed, ApprovalWhy.Mode.QUIET_WINDOW).outcome)
        // Screen taps carry no effect line of their own; only the mode line explains the card.
        assertEquals(listOf(ApprovalWhy.Fact.MODE), prefixed.lines.map { it.fact })
    }

    @Test fun `auto-ok tools run silently in autonomous mode only`() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(tool = "calendar_events", kind = ApprovalKind.OTHER, modeIndex = 1),
            )
        assertEquals(listOf(ApprovalWhy.Fact.MODE), model.lines.map { it.fact })
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.ASK).outcome)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(model, ApprovalWhy.Mode.AUTONOMOUS).outcome)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(model, ApprovalWhy.Mode.FULL).outcome)
        // Other kinds are never quietable, so the quiet window would still show the card.
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.QUIET_WINDOW).outcome)
        assertTrue(row(model, ApprovalWhy.Mode.AUTONOMOUS).current)
        assertFalse(row(model, ApprovalWhy.Mode.ASK).current)
    }

    @Test fun `a must-ask card asks in every mode and says why the quiet window did not skip it`() {
        val ask =
            ApprovalWhy.Ask(
                tool = "futures_order_place",
                kind = ApprovalKind.MONEY,
                mustAsk = true,
                modeIndex = 2,
                quietActive = true,
            )
        val model = ApprovalWhy.model(ask)
        assertEquals(
            listOf(ApprovalWhy.Fact.EFFECT, ApprovalWhy.Fact.MODE, ApprovalWhy.Fact.QUIET_IGNORED),
            model.lines.map { it.fact },
        )
        ApprovalWhy.Mode.entries.forEach { mode ->
            assertEquals("$mode", ApprovalWhy.Outcome.CARD, row(model, mode).outcome)
        }
        assertTrue(row(model, ApprovalWhy.Mode.FULL).current)
        // With no quiet window open there is nothing to explain.
        val calm = ApprovalWhy.model(ask.copy(quietActive = false))
        assertEquals(
            listOf(ApprovalWhy.Fact.EFFECT, ApprovalWhy.Fact.MODE),
            calm.lines.map { it.fact },
        )
    }

    @Test fun `no app line without a stored per-app rule`() {
        val noRule =
            ApprovalWhy.model(
                ApprovalWhy.Ask(tool = "notif_reply", kind = ApprovalKind.MESSAGE, outward = true),
            )
        assertFalse(noRule.lines.any { it.fact == ApprovalWhy.Fact.APP_SETTING })
        val halfGiven =
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = "notif_reply",
                    kind = ApprovalKind.MESSAGE,
                    outward = true,
                    appLabel = "WhatsApp",
                    appLevel = null,
                ),
            )
        assertFalse(halfGiven.lines.any { it.fact == ApprovalWhy.Fact.APP_SETTING })
    }

    @Test fun `outward system calls still get an effect line`() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(tool = "android_shell", kind = ApprovalKind.SYSTEM, outward = true),
            )
        assertEquals(ApprovalWhy.Fact.EFFECT, model.lines.first().fact)
        assertTrue(model.lines.first().outward)
        assertEquals(ApprovalKind.SYSTEM, model.lines.first().kind)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(model, ApprovalWhy.Mode.FULL).outcome)
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.QUIET_WINDOW).outcome)
    }

    @Test fun `a must-ask non-money card runs silent in full approval only`() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = "screen_tap",
                    kind = ApprovalKind.SCREEN,
                    mustAsk = true,
                    modeIndex = 2,
                ),
            )
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.ASK).outcome)
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.AUTONOMOUS).outcome)
        assertEquals(ApprovalWhy.Outcome.SILENT, row(model, ApprovalWhy.Mode.FULL).outcome)
    }

    @Test fun `a money card still asks in full approval`() {
        val model =
            ApprovalWhy.model(
                ApprovalWhy.Ask(
                    tool = "futures_propose",
                    kind = ApprovalKind.MONEY,
                    modeIndex = 2,
                ),
            )
        assertEquals(ApprovalWhy.Outcome.CARD, row(model, ApprovalWhy.Mode.FULL).outcome)
    }
}
