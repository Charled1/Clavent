package dev.clavent.budget.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.midnightTicks
import dev.clavent.quick.QuickChatActivity
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import java.math.BigDecimal

/** The portfolio view, rebuilt off the main thread whenever the store changes. */
@Composable
fun rememberPortfolio(app: ClaventApp): State<PortfolioView?> =
    produceState<PortfolioView?>(null, app) {
        // Also after midnight: stale flags and notes hidden "until tomorrow" depend on the date.
        merge(app.invest.observe(), midnightTicks()).collect {
            value = withContext(Dispatchers.IO) { app.invest.view() }
        }
    }

/** Opens the quick chat with [prompt] in the composer (the user still sends it). */
fun askAssistant(
    context: Context,
    prompt: String,
) = context.startActivity(QuickChatActivity.intent(context, null, prompt = prompt))

@Composable
fun plColor(v: BigDecimal): Color =
    when {
        v.signum() > 0 -> Cp.colors.success
        v.signum() < 0 -> Cp.colors.error
        else -> Cp.colors.labelSecondary
    }

@Composable
fun InvestCard(
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Cp.colors
    Column(
        modifier
            .clip(Radius.lg)
            .background(if (highlight) c.accentSoft else c.bgLayer2)
            .hairline(Radius.lg, if (highlight) c.accent else c.border)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
        content = content,
    )
}

/** An assistant note with "What should I do?" and "Later" (hides it for today). */
@Composable
fun NoteCard(
    text: String,
    onWhatNow: () -> Unit,
    onLater: (() -> Unit)?,
) {
    InvestCard(Modifier.fillMaxWidth(), highlight = true) {
        Text(stringResource(R.string.invest_assistant), style = MaterialTheme.typography.labelMedium, color = Cp.colors.accentText)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            TextButton(onWhatNow) { Text(stringResource(R.string.invest_what_now)) }
            if (onLater != null) TextButton(onLater) { Text(stringResource(R.string.invest_later)) }
        }
    }
}
