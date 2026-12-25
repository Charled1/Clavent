package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.futures.Side
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import java.util.Locale

/** Assistant-style message: a small avatar dot and a hairline card, like the assistant's replies. */
@Composable
internal fun AssistantBubble(content: @Composable () -> Unit) {
    val c = Cp.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.page), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Box(
            Modifier.padding(top = 2.dp).size(26.dp).clip(CircleShape).background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(c.accent))
        }
        Column(
            Modifier.weight(1f).clip(Radius.lg).background(c.bgLayer2).hairline(Radius.lg, c.border).padding(Space.md),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { content() }
    }
}

/** A centred caption between bubbles: scan summaries and status messages. */
@Composable
internal fun FeedCaption(text: String) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xs),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.labelTertiary,
        textAlign = TextAlign.Center,
    )
}

/** Money and percentages on the position card: two decimals, a + for gains. */
internal fun signedCents(
    value: Double,
    locale: Locale = Locale.getDefault(),
): String {
    val text = String.format(locale, "%.2f", value)
    return if (text.trimStart('-').all { it == '0' || !it.isDigit() }) {
        text.removePrefix("-")
    } else if (value > 0) {
        "+$text"
    } else {
        text
    }
}

@Composable
internal fun SideBadge(side: Side) {
    val long = side == Side.LONG
    val tint = if (long) Cp.colors.success else Cp.colors.error
    Text(
        stringResource(if (long) R.string.futures_long else R.string.futures_short),
        Modifier.clip(Radius.sm).background(tint.copy(alpha = 0.14f)).padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = tint,
    )
}

/** Bottom bar: a field that opens the assistant with futures context, plus Chart and Journal. */
@Composable
internal fun AskBar(
    onAsk: () -> Unit,
    onChart: () -> Unit,
    onJournal: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.sm, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = Space.touch)
                .clip(Radius.xl)
                .background(c.input)
                .hairline(Radius.xl, c.borderStrong)
                .clickable(onClickLabel = stringResource(R.string.futures_ask_hint), role = Role.Button, onClick = onAsk)
                .padding(horizontal = Space.lg),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(stringResource(R.string.futures_ask_hint), style = MaterialTheme.typography.bodyLarge, color = c.labelTertiary)
        }
        CpIconButton(CpIcons.Chart, stringResource(R.string.futures_tab_chart), onChart)
        CpIconButton(CpIcons.Notebook, stringResource(R.string.futures_tab_journal), onJournal)
    }
}
