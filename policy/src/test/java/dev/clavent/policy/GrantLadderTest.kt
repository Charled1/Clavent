package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ADR-0064 ladder as amended by the user ruling of 2026-12-13: in full approval nothing cards
 * except money-moving actions ([MoneyActions]) and the owner-only password card (UserOnly).
 * Sor and Otonom rungs are unchanged.
 */
class GrantLadderTest {
    private fun step(input: GrantLadder.Inputs) = GrantLadder.step(input)

    @Test fun `full approval silences a stored always-ask card`() {
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(GrantLadder.Inputs(mustAsk = true, verdict = TaskCalls.Verdict.ASK, fullEffective = true)),
        )
    }

    @Test fun `full approval silences card-required outward and unknown verdicts`() {
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.ASK, fullEffective = true, outward = true)),
        )
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(
                GrantLadder.Inputs(
                    verdict = TaskCalls.Verdict.ASK,
                    fullEffective = true,
                    phoneMcpTaskBlocked = true,
                ),
            ),
        )
    }

    @Test fun `full approval still cards money actions`() {
        assertEquals(
            GrantLadder.Step.CARD,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, fullEffective = true, money = true)),
        )
        assertEquals(
            GrantLadder.Step.CARD,
            step(
                GrantLadder.Inputs(
                    mustAsk = true,
                    verdict = TaskCalls.Verdict.ASK,
                    fullEffective = true,
                    money = true,
                ),
            ),
        )
    }

    @Test fun `a task allow-list still decides money calls without a card`() {
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(
                GrantLadder.Inputs(
                    verdict = TaskCalls.Verdict.APPROVE,
                    fullEffective = true,
                    money = true,
                    hasTaskGrant = true,
                ),
            ),
        )
        assertEquals(
            GrantLadder.Step.DENY,
            step(
                GrantLadder.Inputs(
                    verdict = TaskCalls.Verdict.DENY,
                    fullEffective = true,
                    money = true,
                    hasTaskGrant = true,
                ),
            ),
        )
    }

    @Test fun `user-only cards even in full approval`() {
        assertEquals(
            GrantLadder.Step.CARD,
            step(
                GrantLadder.Inputs(
                    mustAsk = true,
                    userOnly = true,
                    verdict = TaskCalls.Verdict.APPROVE,
                    fullEffective = true,
                ),
            ),
        )
    }

    @Test fun `ask mode is unchanged`() {
        assertEquals(GrantLadder.Step.CARD, step(GrantLadder.Inputs(mustAsk = true)))
        assertEquals(GrantLadder.Step.TRY_EXPLICIT_THEN_TASK, step(GrantLadder.Inputs()))
        assertEquals(
            GrantLadder.Step.CARD,
            step(GrantLadder.Inputs(phoneMcpTaskBlocked = true)),
        )
    }

    @Test fun `autonomous mode is unchanged`() {
        assertEquals(
            GrantLadder.Step.TRY_EXPLICIT,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, outward = true, autoActive = true)),
        )
        assertEquals(
            GrantLadder.Step.ALLOW,
            step(GrantLadder.Inputs(verdict = TaskCalls.Verdict.APPROVE, autoActive = true, money = true)),
        )
        assertEquals(
            GrantLadder.Step.CARD,
            step(GrantLadder.Inputs(mustAsk = true, autoActive = true)),
        )
    }
}
