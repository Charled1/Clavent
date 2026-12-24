package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.decision.DecisionRules
import dev.clavent.decision.DecisionStats
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import kotlinx.coroutines.delay

/**
 * Design plan Faz 2: before sending, one line on what will happen — a message out asks first; with the decision model on,
 * whether it is a phone job or plain chat. Waits for a pause in typing; one short request per pause.
 */
@Composable
fun TypingPreview(
    app: ClaventApp,
    text: String,
) {
    var outward by remember { mutableStateOf(false) }
    var p by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(text) {
        val t = text.trim()
        if (t.isEmpty() || t.startsWith("/")) {
            outward = false
            p = null
            return@LaunchedEffect
        }
        delay(PAUSE_MS)
        outward = ComposePreview.outward(t)
        p = if (app.settings.decision.value.enabled && t.length >= MIN_CHARS) app.decisions.probe(t, DecisionStats.Kind.PREVIEW) else null
    }
    if (text.isBlank()) return
    val res =
        when {
            outward -> R.string.preview_outward
            p == null -> return
            DecisionRules.chatOnly(p) -> R.string.preview_chat
            p!! >= 0.5 -> R.string.preview_job
            else -> return
        }
    val warn = outward
    Column(
        Modifier.fillMaxWidth().clip(Radius.md)
            .background(if (warn) Cp.colors.warnSoft else Cp.colors.accentSoft)
            .hairline(Radius.md, (if (warn) Cp.colors.warn else Cp.colors.accent).copy(alpha = 0.5f))
            .padding(horizontal = Space.md, vertical = Space.sm),
    ) {
        Text(stringResource(res), style = MaterialTheme.typography.labelLarge, color = if (warn) Cp.colors.onWarnSoft else Cp.colors.labelPrimary)
    }
}

private const val PAUSE_MS = 700L
private const val MIN_CHARS = 6
