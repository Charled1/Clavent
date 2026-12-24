package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook

/**
 * Stitch 34: why a card was asked, and what each mode would have done with the same call —
 * display only. The outcomes are not a second policy: they compose the same pure pieces
 * [ApprovalCenter.ask] composes ([TaskCalls.verdict] over AutoPolicy, then [GrantLadder.step],
 * then the quiet window), evaluated for a plain chat call with no task grant and no scoped
 * grant — which is the state a showing card is in (a grant that answered shows no card).
 * Hardline and AppAccess OFF never reach a card, so they never appear here either.
 */
object ApprovalWhy {
    /** One pill row under "Neden soruldu?". */
    enum class Fact { EFFECT, APP_SETTING, MODE, QUIET_IGNORED }

    data class Line(
        val fact: Fact,
        val kind: ApprovalKind? = null,
        val outward: Boolean = false,
        val appLabel: String? = null,
        val level: AccessLevel? = null,
        val modeIndex: Int = -1,
    )

    /** A mode row of the table; [QUIET_WINDOW] is the ten-minute "don't ask again" window. */
    enum class Mode { ASK, AUTONOMOUS, FULL, QUIET_WINDOW }

    /** [CARD] the card shows, [SILENT] the call runs without asking, [QUIET] the window answers it. */
    enum class Outcome { CARD, SILENT, QUIET }

    data class ModeRow(
        val mode: Mode,
        val outcome: Outcome,
        val current: Boolean,
    )

    /** Everything known about a card when it was asked; [modeIndex] is 0 ask, 1 autonomous, 2 full. */
    data class Ask(
        val tool: String,
        val kind: ApprovalKind,
        val outward: Boolean = false,
        val mustAsk: Boolean = false,
        val appLabel: String? = null,
        val appLevel: AccessLevel? = null,
        val modeIndex: Int = 0,
        val quietActive: Boolean = false,
    )

    data class Model(
        val lines: List<Line>,
        val rows: List<ModeRow>,
    )

    /** Stateless probe: a fresh [TaskCalls] has no task window and holds no grants. */
    private val probe = TaskCalls()

    fun model(ask: Ask): Model = Model(lines(ask), modeRows(ask))

    fun lines(ask: Ask): List<Line> =
        buildList {
            if (ask.outward || ApprovalLook.hasEffectLine(ask.kind)) {
                add(Line(Fact.EFFECT, kind = ask.kind, outward = ask.outward))
            }
            if (ask.appLabel != null && ask.appLevel != null) {
                add(Line(Fact.APP_SETTING, appLabel = ask.appLabel, level = ask.appLevel))
            }
            add(Line(Fact.MODE, modeIndex = ask.modeIndex))
            if (ask.mustAsk && ask.quietActive) add(Line(Fact.QUIET_IGNORED))
        }

    fun modeRows(ask: Ask): List<ModeRow> =
        listOf(
            ModeRow(Mode.ASK, outcome(ask, auto = false, full = false), ask.modeIndex == 0),
            ModeRow(Mode.AUTONOMOUS, outcome(ask, auto = true, full = false), ask.modeIndex == 1),
            ModeRow(Mode.FULL, outcome(ask, auto = true, full = true), ask.modeIndex == 2),
            ModeRow(Mode.QUIET_WINDOW, quietOutcome(ask), current = false),
        )

    /** The ladder's answer for one hypothetical mode: only ALLOW runs without a card. */
    private fun outcome(
        ask: Ask,
        auto: Boolean,
        full: Boolean,
    ): Outcome {
        val verdict = probe.verdict(ask.tool.substringAfterLast("__"), auto, full, grant = null)
        val step =
            GrantLadder.step(
                GrantLadder.Inputs(
                    mustAsk = ask.mustAsk,
                    verdict = verdict,
                    outward = ask.outward,
                    fullEffective = full,
                    autoActive = auto,
                    money = MoneyActions.isMoney(ask.tool),
                ),
            )
        return if (step == GrantLadder.Step.ALLOW) Outcome.SILENT else Outcome.CARD
    }

    /** As [ApprovalCenter.quietSkips], with the window supposed open: must-ask cards still ask. */
    private fun quietOutcome(ask: Ask): Outcome {
        return if (!ask.mustAsk && ApprovalLook.quietable(ask.kind)) Outcome.QUIET else Outcome.CARD
    }
}
