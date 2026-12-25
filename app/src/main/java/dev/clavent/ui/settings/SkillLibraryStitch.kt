package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.chat.SkillLibraryState
import dev.clavent.chat.SkillSource
import dev.clavent.chat.SkillToolUse
import dev.clavent.mcp.Risk
import dev.clavent.mcp.untrusted
import dev.clavent.ui.FormDone
import dev.clavent.ui.FormPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.toolName

@Composable
private fun sourceLabelRes(source: SkillSource): Int =
    when (source) {
        SkillSource.BUNDLED -> R.string.skill_library_source_bundled
        SkillSource.IMPORTED -> R.string.skill_library_source_imported
        SkillSource.PROPOSED -> R.string.skill_library_source_proposed
        SkillSource.UNKNOWN -> R.string.skill_library_source_unknown
    }

@Composable
private fun riskLabelRes(risk: Risk): Int =
    when (risk) {
        Risk.READ -> R.string.skill_library_risk_read
        Risk.WRITE -> R.string.skill_library_risk_write
        Risk.SENSITIVE -> R.string.skill_library_risk_sensitive
        Risk.DANGEROUS -> R.string.skill_library_risk_dangerous
    }

@Composable
private fun stateLabelRes(state: SkillLibraryState): Int =
    when (state) {
        SkillLibraryState.ENABLED -> R.string.decision_on
        SkillLibraryState.DISABLED -> R.string.decision_off
        SkillLibraryState.DRAFT -> R.string.skill_library_state_draft
    }

/** Where a skill came from and the most it may touch, for its line in a list. */
@Composable
internal fun skillOrigin(item: SkillLibraryItem): String =
    "${stringResource(sourceLabelRes(item.source))}, ${stringResource(riskLabelRes(item.risk)).lowercase()}"

/** The preview's callbacks, bundled so the content stays under the parameter limit. */
internal data class SkillPreviewActions(
    val onEnable: () -> Unit,
    val onDisable: () -> Unit = {},
    val onDelete: (() -> Unit)? = null,
    val onDismiss: () -> Unit,
)

/**
 * What a skill is before it is turned on, whatever its source: every tool it names (card-required ones in
 * warning colour, unregistered ones blocking it), then the instructions themselves inside an `<untrusted>`
 * wrapper. Nothing here runs anything.
 */
@Composable
internal fun SkillAbout(
    item: SkillLibraryItem,
    busy: Boolean,
) {
    MoneyText(item.description)
    MoneyNote("${skillOrigin(item)}, ${stringResource(stateLabelRes(item.state)).lowercase()}")
    item.hash?.let { MoneyNote(stringResource(R.string.skill_draft_hash, it)) }
    Spacer(Modifier.height(Space.lg))
    SkillToolsSection(item)
    Spacer(Modifier.height(Space.lg))
    SkillInstructionsBox(item)
    if (busy) MoneyNote(stringResource(R.string.mcp_skills_busy), Modifier.padding(top = Space.sm))
}

/** What the skill is, and the one thing that can be done about it. */
@Composable
internal fun SkillPreviewContent(
    item: SkillLibraryItem,
    busy: Boolean,
    actions: SkillPreviewActions,
) {
    SkillAbout(item, busy)
    if (item.state == SkillLibraryState.ENABLED) {
        FormDone(stringResource(R.string.skill_library_disable), enabled = !busy, onClick = actions.onDisable)
    } else {
        FormDone(stringResource(R.string.skill_library_enable), enabled = !busy && item.canEnable, onClick = actions.onEnable)
    }
    actions.onDelete?.let { DiagGo(stringResource(R.string.remove), enabled = !busy, color = Cp.colors.error, onClick = it) }
}

/** What the skill may use: known tools plainly, those that also ask in autonomous mode in warning colour, unknown ones as errors. */
@Composable
internal fun SkillToolsSection(item: SkillLibraryItem) {
    Column {
        Text(stringResource(R.string.skill_library_tools), style = MaterialTheme.typography.titleSmall, color = Cp.colors.labelPrimary)
        if (item.tools.isEmpty()) {
            Text(stringResource(R.string.skill_library_no_tools), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
        item.tools.forEach { tool -> SkillToolRow(tool, last = tool == item.tools.last()) }
        if (!item.canEnable) {
            Text(stringResource(R.string.skill_library_blocked), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.warn)
        }
    }
}

@Composable
private fun SkillToolRow(
    tool: SkillToolUse,
    last: Boolean,
) {
    val risk = tool.risk
    val says =
        when {
            !tool.known -> stringResource(R.string.skill_library_unknown_tool)
            tool.cardRequired -> stringResource(R.string.skill_library_card_required)
            risk != null -> stringResource(riskLabelRes(risk))
            else -> stringResource(R.string.skill_library_unknown_tool)
        }
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            toolName(tool.name),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelPrimary,
        )
        Text(
            says,
            style = MaterialTheme.typography.bodySmall,
            color =
                when {
                    !tool.known -> Cp.colors.warn
                    tool.cardRequired -> Cp.colors.warn
                    else -> Cp.colors.labelTertiary
                },
        )
    }
    if (!last) HorizontalDivider(color = Cp.colors.border)
}

/** The instructions, shown as data inside the same `<untrusted>` wrapper the agent's tool results use. */
@Composable
internal fun SkillInstructionsBox(item: SkillLibraryItem) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(stringResource(R.string.skill_library_untrusted), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
        SkillCode(untrusted("skill-${item.name}", item.body))
    }
}

/** A skill's own text, as code, in full: it is read before it is allowed. */
@Composable
internal fun SkillCode(text: String) =
    Text(
        text,
        Modifier.fillMaxWidth().clip(Radius.md).background(Cp.colors.codeBlock).padding(Space.md),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = Cp.colors.labelPrimary,
    )

/** A skill's page over the settings; what can be done with it is inside [SkillPreviewContent]. */
@Composable
internal fun SkillPreviewPage(
    item: SkillLibraryItem,
    busy: Boolean,
    actions: SkillPreviewActions,
) = FormPage(item.name, actions.onDismiss) { SkillPreviewContent(item, busy, actions) }
