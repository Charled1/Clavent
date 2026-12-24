package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyText
import dev.clavent.engine.AgentLimits
import dev.clavent.ui.theme.LocalSettingsFocus
import dev.clavent.ui.theme.Space

/** One tunable guard knob: its strings, hard range and default, and how to read/write it. */
private data class LimitRowSpec(
    val title: Int,
    val desc: Int,
    val range: IntRange,
    val default: Int,
    val read: (AgentLimits) -> Int,
    val write: (AgentLimits, Int) -> AgentLimits,
)

private val PHONE_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_phone_shape,
            R.string.agent_limit_phone_shape_desc,
            AgentLimits.PHONE_SHAPE_RANGE,
            AgentLimits.DEFAULT_PHONE_SHAPE_LIMIT,
            { it.phoneShapeLimit },
            { current, value -> current.copy(phoneShapeLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_phone_similar,
            R.string.agent_limit_phone_similar_desc,
            AgentLimits.PHONE_SIMILAR_RANGE,
            AgentLimits.DEFAULT_PHONE_SIMILAR_LIMIT,
            { it.phoneSimilarLimit },
            { current, value -> current.copy(phoneSimilarLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_phone_window,
            R.string.agent_limit_phone_window_desc,
            AgentLimits.PHONE_TOOL_WINDOW_RANGE,
            AgentLimits.DEFAULT_PHONE_TOOL_WINDOW_LIMIT,
            { it.phoneToolWindowLimit },
            { current, value -> current.copy(phoneToolWindowLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_phone_turn,
            R.string.agent_limit_phone_turn_desc,
            AgentLimits.PHONE_TOOL_TURN_RANGE,
            AgentLimits.DEFAULT_PHONE_TOOL_TURN_LIMIT,
            { it.phoneToolTurnLimit },
            { current, value -> current.copy(phoneToolTurnLimit = value) },
        ),
    )

private val READ_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_read_shape,
            R.string.agent_limit_read_shape_desc,
            AgentLimits.READ_SHAPE_RANGE,
            AgentLimits.DEFAULT_READ_SHAPE_LIMIT,
            { it.readShapeLimit },
            { current, value -> current.copy(readShapeLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_read_similar,
            R.string.agent_limit_read_similar_desc,
            AgentLimits.READ_SIMILAR_RANGE,
            AgentLimits.DEFAULT_READ_SIMILAR_LIMIT,
            { it.readSimilarLimit },
            { current, value -> current.copy(readSimilarLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_read_window,
            R.string.agent_limit_read_window_desc,
            AgentLimits.READ_TOOL_WINDOW_RANGE,
            AgentLimits.DEFAULT_READ_TOOL_WINDOW_LIMIT,
            { it.readToolWindowLimit },
            { current, value -> current.copy(readToolWindowLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_read_turn,
            R.string.agent_limit_read_turn_desc,
            AgentLimits.READ_TOOL_TURN_RANGE,
            AgentLimits.DEFAULT_READ_TOOL_TURN_LIMIT,
            { it.readToolTurnLimit },
            { current, value -> current.copy(readToolTurnLimit = value) },
        ),
    )

private val WRITE_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_write_shape,
            R.string.agent_limit_write_shape_desc,
            AgentLimits.WRITE_SHAPE_RANGE,
            AgentLimits.DEFAULT_WRITE_SHAPE_LIMIT,
            { it.writeShapeLimit },
            { current, value -> current.copy(writeShapeLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_write_similar,
            R.string.agent_limit_write_similar_desc,
            AgentLimits.WRITE_SIMILAR_RANGE,
            AgentLimits.DEFAULT_WRITE_SIMILAR_LIMIT,
            { it.writeSimilarLimit },
            { current, value -> current.copy(writeSimilarLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_write_window,
            R.string.agent_limit_write_window_desc,
            AgentLimits.WRITE_TOOL_WINDOW_RANGE,
            AgentLimits.DEFAULT_WRITE_TOOL_WINDOW_LIMIT,
            { it.writeToolWindowLimit },
            { current, value -> current.copy(writeToolWindowLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_write_turn,
            R.string.agent_limit_write_turn_desc,
            AgentLimits.WRITE_TOOL_TURN_RANGE,
            AgentLimits.DEFAULT_WRITE_TOOL_TURN_LIMIT,
            { it.writeToolTurnLimit },
            { current, value -> current.copy(writeToolTurnLimit = value) },
        ),
    )

private val OUTWARD_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_outward_shape,
            R.string.agent_limit_outward_shape_desc,
            AgentLimits.OUTWARD_SHAPE_RANGE,
            AgentLimits.DEFAULT_OUTWARD_SHAPE_LIMIT,
            { it.outwardShapeLimit },
            { current, value -> current.copy(outwardShapeLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_outward_similar,
            R.string.agent_limit_outward_similar_desc,
            AgentLimits.OUTWARD_SIMILAR_RANGE,
            AgentLimits.DEFAULT_OUTWARD_SIMILAR_LIMIT,
            { it.outwardSimilarLimit },
            { current, value -> current.copy(outwardSimilarLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_outward_window,
            R.string.agent_limit_outward_window_desc,
            AgentLimits.OUTWARD_TOOL_WINDOW_RANGE,
            AgentLimits.DEFAULT_OUTWARD_TOOL_WINDOW_LIMIT,
            { it.outwardToolWindowLimit },
            { current, value -> current.copy(outwardToolWindowLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_outward_turn,
            R.string.agent_limit_outward_turn_desc,
            AgentLimits.OUTWARD_TOOL_TURN_RANGE,
            AgentLimits.DEFAULT_OUTWARD_TOOL_TURN_LIMIT,
            { it.outwardToolTurnLimit },
            { current, value -> current.copy(outwardToolTurnLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_outward_shared_window,
            R.string.agent_limit_outward_shared_window_desc,
            AgentLimits.OUTWARD_WINDOW_RANGE,
            AgentLimits.DEFAULT_OUTWARD_WINDOW_LIMIT,
            { it.outwardWindowLimit },
            { current, value -> current.copy(outwardWindowLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_outward_shared_turn,
            R.string.agent_limit_outward_shared_turn_desc,
            AgentLimits.OUTWARD_TURN_RANGE,
            AgentLimits.DEFAULT_OUTWARD_TURN_LIMIT,
            { it.outwardTurnLimit },
            { current, value -> current.copy(outwardTurnLimit = value) },
        ),
    )

private val TURN_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_step,
            R.string.agent_limit_step_desc,
            AgentLimits.STEP_RANGE,
            AgentLimits.DEFAULT_STEP_LIMIT,
            { it.stepLimit },
            { current, value -> current.copy(stepLimit = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_loop_timeout,
            R.string.agent_limit_loop_timeout_desc,
            AgentLimits.LOOP_TIMEOUT_RANGE,
            AgentLimits.DEFAULT_LOOP_TIMEOUT_SEC,
            { it.loopContinueTimeoutSec },
            { current, value -> current.copy(loopContinueTimeoutSec = value) },
        ),
    )

private val BROWSER_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_browser_idle,
            R.string.agent_limit_browser_idle_desc,
            AgentLimits.BROWSER_IDLE_RANGE,
            AgentLimits.DEFAULT_BROWSER_IDLE_MINUTES,
            { it.browserIdleMinutes },
            { current, value -> current.copy(browserIdleMinutes = value) },
        ),
    )

private val SUBAGENT_ROWS =
    listOf(
        LimitRowSpec(
            R.string.agent_limit_subagent_depth,
            R.string.agent_limit_subagent_depth_desc,
            AgentLimits.SUBAGENT_DEPTH_RANGE,
            AgentLimits.DEFAULT_SUBAGENT_MAX_DEPTH,
            { it.subagentMaxDepth },
            { current, value -> current.copy(subagentMaxDepth = value) },
        ),
        LimitRowSpec(
            R.string.agent_limit_subagent_parallel,
            R.string.agent_limit_subagent_parallel_desc,
            AgentLimits.SUBAGENT_PARALLEL_RANGE,
            AgentLimits.DEFAULT_SUBAGENT_MAX_PARALLEL,
            { it.subagentMaxParallel },
            { current, value -> current.copy(subagentMaxParallel = value) },
        ),
    )

/**
 * Settings → Ajan sınırları (Agent limits): the parametric loop-guard budgets the engine used to
 * freeze in code — per-class shape/similar/window/turn limits, the turn step budget and the
 * loop-question timeout — plus the browser idle close. Every slider is bounded by the same hard
 * range the engine clamps to again; OUTWARD stays within about twice its defaults. Hardline,
 * policy and approval rules are not here: they never become settings.
 */
@Composable
fun AgentLimitsPage(app: ClaventApp) {
    val limits by app.settings.agentLimits.collectAsState()

    AgentLimitsContent(limits, app.settings::setAgentLimits, app.settings::resetAgentLimits)
}

@Composable
internal fun AgentLimitsContent(
    limits: AgentLimits,
    onChange: (AgentLimits) -> Unit,
    onReset: () -> Unit,
) {
    val step = TURN_ROWS.first()
    var stepsOpen by rememberSaveable { mutableStateOf(false) }
    Column {
        PageSaid(
            listOf(said(stringResource(R.string.rights_steps), pluralStringResource(R.plurals.rights_word_steps, limits.stepLimit, limits.stepLimit)) { stepsOpen = !stepsOpen }),
        )
        if (stepsOpen) LimitSlider(step, limits, last = true, onChange)
        MoneyText(stringResource(R.string.rights_limits_why), Modifier.padding(bottom = Space.lg))
        LimitSection(R.string.agent_limits_turn_section, TURN_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_phone_section, PHONE_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_read_section, READ_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_write_section, WRITE_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_outward_section, OUTWARD_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_browser_section, BROWSER_ROWS, limits, onChange)
        LimitSection(R.string.agent_limits_subagent_section, SUBAGENT_ROWS, limits, onChange, last = true)
        MoneyGo(stringResource(R.string.agent_limits_reset), Modifier.padding(top = Space.md), onClick = onReset)
    }
}

/** A family of limits, folded: how many of them were moved is said without opening it. A search hit inside opens it. */
@Composable
private fun LimitSection(
    title: Int,
    rows: List<LimitRowSpec>,
    limits: AgentLimits,
    onChange: (AgentLimits) -> Unit,
    last: Boolean = false,
) {
    val focus = LocalSettingsFocus.current
    if (focus != null && rows.any { stringResource(it.title) == focus }) {
        PlainSection(stringResource(title)) { LimitSliders(rows, limits, onChange) }
        return
    }
    val moved = rows.count { it.read(limits) != it.default }
    DiagFold(
        stringResource(title),
        if (moved == 0) stringResource(R.string.rights_limits_default) else pluralStringResource(R.plurals.rights_limits_moved, moved, moved),
        last,
    ) { LimitSliders(rows, limits, onChange) }
}

@Composable
private fun LimitSliders(
    rows: List<LimitRowSpec>,
    limits: AgentLimits,
    onChange: (AgentLimits) -> Unit,
) = rows.forEachIndexed { i, spec -> LimitSlider(spec, limits, i == rows.lastIndex, onChange) }

@Composable
private fun LimitSlider(
    spec: LimitRowSpec,
    limits: AgentLimits,
    last: Boolean,
    onChange: (AgentLimits) -> Unit,
) = PlainSlider(
    stringResource(spec.title),
    spec.read(limits),
    spec.range,
    detail = stringResource(spec.desc),
    note = stringResource(R.string.agent_limit_range, spec.range.first, spec.range.last, spec.default),
    last = last,
) { onChange(spec.write(limits, it)) }
