package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.Tag

/** One decision: what changed, why, who, how the trades have done since, and the one-tap way back. */
@Composable
internal fun RuleChangeRow(
    view: RuleChangeView,
    onUndo: () -> Unit,
) {
    val context = LocalContext.current
    val c = Cp.colors
    val change = view.change
    val gone = view.undone || change.rejected
    val byAgent = !change.rejected && change.undoes == null && whoKindOf(change) != WhoKind.USER
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.md),
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(if (byAgent) c.accentSoft else c.bgModule),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (byAgent) CpIcons.Sparkles else CpIcons.Person,
                null,
                Modifier.size(16.dp),
                tint = if (byAgent) c.accentText else c.labelSecondary,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    ruleChangeName(context, change),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (gone) c.labelSecondary else c.labelPrimary,
                )
                ruleChangeValues(context, change)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.titleSmall,
                        color = if (gone) c.labelTertiary else c.labelPrimary,
                        textDecoration = if (gone) TextDecoration.LineThrough else null,
                    )
                }
            }
            ruleChangeReason(context, change)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            }
            Text(
                listOfNotNull(ruleChangeWho(context, change), view.effect?.let { ruleEffectText(context, it) }).joinToString("\n"),
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
            )
            if (view.undone) Tag(stringResource(R.string.rule_tag_undone))
        }
        if (view.undoable) {
            TextButton(onClick = onUndo) { Text(stringResource(R.string.futures_revert)) }
        }
    }
}
