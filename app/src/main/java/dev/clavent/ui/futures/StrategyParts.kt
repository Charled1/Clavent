package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyStepKind
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill

/** Parts shared by the strategies page, the detail page and the cockpit. */

/** Green and red are kept for money that was really made or lost; a rounded zero is neither. */
@Composable
internal fun gainTone(value: Double): Color =
    when {
        value >= GAIN_SHOWN -> Cp.colors.success
        value <= -GAIN_SHOWN -> Cp.colors.error
        else -> Cp.colors.labelPrimary
    }

/** A rule in the agent's own notation. */
@Composable
internal fun RuleText(
    text: String,
    maxLines: Int = Int.MAX_VALUE,
) = Text(
    text,
    Modifier.fillMaxWidth().padding(top = Space.xs).clip(Radius.md).background(Cp.colors.codeBlock)
        .padding(horizontal = Space.md, vertical = Space.sm),
    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
    color = Cp.colors.labelPrimary,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
)

@Composable
internal fun StatusChip(status: StrategyStatus) {
    val c = Cp.colors
    val proven = status == StrategyStatus.PROVEN
    Row(
        Modifier.clip(CircleShape).background(if (proven) c.accentSoft else c.bgModule).padding(horizontal = 10.dp, vertical = Space.xs),
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (proven) Icon(CpIcons.Shield, null, Modifier.size(14.dp), tint = c.accentText)
        Text(
            stringResource(strategyStatusRes(status)),
            style = MaterialTheme.typography.labelMedium,
            color = if (proven) c.accentText else c.labelSecondary,
        )
    }
}

/** A round icon on a line that runs on to the next node. */
@Composable
internal fun TimelineNode(
    icon: ImageVector,
    tint: Color,
    last: Boolean,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    val tap = if (onClick == null) Modifier else Modifier.clip(Radius.md).clickable(role = Role.Button, onClick = onClick)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).then(tap), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(32.dp).clip(CircleShape).panelFill().hairline(CircleShape, c.borderStrong),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(16.dp), tint = tint) }
            if (!last) Box(Modifier.width(1.dp).weight(1f).background(c.borderStrong))
        }
        Column(
            Modifier.weight(1f).padding(top = Space.xs, bottom = if (last) Space.sm else Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.xxs),
        ) { content() }
    }
}

/** One step of a strategy's life with its reason, as a node of the notebook. */
@Composable
internal fun DiaryRow(
    entry: DiaryEntry,
    last: Boolean,
    onClick: (() -> Unit)? = null,
) {
    val c = Cp.colors
    val context = LocalContext.current
    val kind = entry.step.kind
    val (icon, tint) =
        when (StrategyJudge.statusAfter(kind)) {
            StrategyStatus.PROVEN -> CpIcons.Shield to c.accentText
            StrategyStatus.TRIAL ->
                (if (kind == StrategyStepKind.WEAKENED || kind == StrategyStepKind.INHERITED) CpIcons.Hourglass else CpIcons.Check) to c.accentText
            StrategyStatus.REFUSED -> CpIcons.Close to c.labelSecondary
            StrategyStatus.RETIRED -> CpIcons.Moon to c.labelSecondary
        }
    TimelineNode(icon, tint, last, onClick) {
        Text(strategyStepTitle(context, entry.strategy.name, entry.step), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
        Text(strategyStepWhy(context, entry.step), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        Text(
            historyDateText(entry.step.at, LocalConfiguration.current.locales[0]),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
    }
}

private const val GAIN_SHOWN = 0.005
