package dev.clavent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.chat.SkillLibraryItem
import dev.clavent.chat.SkillLibraryState
import dev.clavent.chat.SkillSource
import dev.clavent.chat.SkillToolUse
import dev.clavent.mcp.Risk
import dev.clavent.mcp.untrusted
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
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
 * The preview shown before any skill is enabled, whatever its source: every tool it names (card-required
 * ones in warning colour, unregistered ones in error colour and blocking Enable), then the instructions
 * themselves inside an `<untrusted>` wrapper. Nothing here runs anything.
 */
@Composable
internal fun SkillPreviewContent(
    item: SkillLibraryItem,
    busy: Boolean,
    actions: SkillPreviewActions,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(item.description, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        Text(
            "${skillOrigin(item)}, ${stringResource(stateLabelRes(item.state)).lowercase()}",
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        item.hash?.let { hash ->
            Text(
                stringResource(R.string.skill_draft_hash, hash),
                style = MaterialTheme.typography.labelSmall,
                color = Cp.colors.labelSecondary,
                fontFamily = FontFamily.Monospace,
            )
        }
        SkillToolsSection(item)
        SkillInstructionsBox(item)
        if (busy) {
            Text(
                stringResource(R.string.mcp_skills_busy),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
        SkillPreviewButtons(item, busy, actions)
    }
}

@Composable
private fun SkillPreviewButtons(
    item: SkillLibraryItem,
    busy: Boolean,
    actions: SkillPreviewActions,
) {
    if (item.state == SkillLibraryState.ENABLED) {
        CpButton(
            stringResource(R.string.skill_library_disable),
            onClick = actions.onDisable,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
        )
    } else {
        CpButton(
            stringResource(R.string.skill_library_enable),
            onClick = actions.onEnable,
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && item.canEnable,
        )
    }
    Row {
        MoneyGo(stringResource(R.string.dialog_cancel), Modifier, Cp.colors.labelSecondary, actions.onDismiss)
        actions.onDelete?.let { onDelete ->
            Spacer(Modifier.weight(1f))
            if (busy) {
                DiagGo(stringResource(R.string.remove), enabled = false, onClick = onDelete)
            } else {
                MoneyGo(stringResource(R.string.remove), Modifier, Cp.colors.error, onDelete)
            }
        }
    }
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

/** A skill's own text, as code that scrolls inside its place. */
@Composable
internal fun SkillCode(text: String) {
    Column(
        Modifier.fillMaxWidth().clip(Radius.md).background(Cp.colors.codeBlock).heightIn(max = 240.dp)
            .verticalScroll(rememberScrollState()).padding(Space.md),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = Cp.colors.labelPrimary)
    }
}

/** The preview as a dialog over the settings page; the actions live inside [SkillPreviewContent]. */
@Composable
internal fun SkillPreviewDialog(
    item: SkillLibraryItem,
    busy: Boolean,
    actions: SkillPreviewActions,
) {
    Dialog(onDismissRequest = actions.onDismiss) {
        Surface(shape = Radius.xl, color = Cp.colors.bgLayer1, contentColor = Cp.colors.labelPrimary) {
            Column {
                Text(
                    item.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = Cp.colors.labelPrimary,
                    modifier = Modifier.padding(horizontal = Space.lg, vertical = Space.md),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SkillPreviewContent(item, busy, actions)
            }
        }
    }
}
