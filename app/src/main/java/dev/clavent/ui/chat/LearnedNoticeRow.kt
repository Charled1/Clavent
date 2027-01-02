package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.memory.decodeSuggestionArg
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** Keep errors distinct from assistant replies even without colour. */
@Composable
internal fun PlainNoticeRow(item: ChatItem.Notice) {
    if (item.isError) {
        Row(
            Modifier.background(Cp.colors.bgModule, Radius.md).padding(Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Icon(CpIcons.Warning, null, Modifier.size(20.dp), tint = Cp.colors.error)
            Text(item.text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        }
        return
    }
    Text(
        item.text,
        Modifier.padding(vertical = Space.xs),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
}

/**
 * A learning suggestion under a reply (öğrenen hafıza): "Öğrendim: …" with Kaydet / Yoksay. When it contradicts a
 * saved memory it shows both texts and asks: update, keep both, or ignore. [onResolve] gets (save, beside).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LearnedNoticeRow(
    item: ChatItem.Notice,
    onResolve: (save: Boolean, beside: Boolean) -> Unit,
) {
    val candidate = decodeSuggestionArg(item.actionArg) ?: return
    val change = candidate.replacesText.isNotBlank()
    Column(Modifier.padding(vertical = Space.xs)) {
        Text(
            item.text,
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        if (change) {
            Text(stringResource(R.string.memory_change_review), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        }
        FlowRow(
            Modifier.padding(top = Space.xs),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            val save = stringResource(if (change) R.string.learned_update else R.string.learned_save)
            CpChip(save, onClick = { onResolve(true, false) }, active = true)
            if (change) {
                CpChip(stringResource(R.string.learned_both), onClick = { onResolve(true, true) }, active = false)
            }
            CpChip(stringResource(R.string.learned_ignore), onClick = { onResolve(false, false) }, active = false)
        }
    }
}
