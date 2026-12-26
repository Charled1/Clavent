package dev.clavent.support

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.chat.ChatItem
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Asks for a star right under a job that has just gone well (ADR-0125). Being shown already counts as asked, so a card
 * that is simply passed over does not come back the next day; the next message takes it away.
 */
@Composable
fun StarAsk(
    app: ClaventApp,
    items: List<ChatItem>,
    busy: Boolean,
    tourDone: Boolean,
) {
    val context = LocalContext.current
    var worked by remember { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(busy) {
        if (busy) {
            worked = true
            shown = false
        } else if (worked) {
            worked = false
            shown = Star.wentWell(items) && tourDone && takeTurn(app.settings, System.currentTimeMillis())
        }
    }
    if (!shown || busy || items.isEmpty()) return
    StarCard(
        onOpen = {
            shown = false
            openStar(context, app.settings)
        },
        onNo = { shown = false },
    )
}

/** Counts the job; true when the question is due, which is then written down as asked and moves the coffee card on. */
internal fun takeTurn(
    settings: AppSettings,
    now: Long,
): Boolean {
    val star = settings.star.value
    if (star.asked >= Star.MAX_ASKS) return false
    val nextAt = if (Star.needsStart(star.nextAt, now)) now + Star.FIRST_MS else star.nextAt
    val jobs = (star.jobs + 1).coerceAtMost(Star.JOBS)
    val coffeeAt = settings.coffeeNextAt.value
    val ask = Star.due(star.asked, jobs, nextAt, now) && !Star.coffeeJustAsked(coffeeAt, now)
    settings.setStar(
        if (ask) AppSettings.StarAsked(star.asked + 1, jobs, now + Star.AGAIN_MS) else AppSettings.StarAsked(star.asked, jobs, nextAt),
    )
    if (ask) settings.setCoffeeNextAt(Coffee.nextFrom(now))
    return ask
}

/** Opens the project's page and never asks again; the star itself is given there. */
internal fun openStar(
    context: android.content.Context,
    settings: AppSettings,
) {
    settings.setStar(settings.star.value.copy(asked = Star.MAX_ASKS))
    openPage(context, Star.URL)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StarCard(
    onOpen: () -> Unit,
    onNo: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs).clip(Radius.lg)
            .background(c.bgModule).hairline(Radius.lg, c.border).padding(start = Space.md, end = Space.md, top = Space.md),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md), verticalAlignment = Alignment.CenterVertically) {
            StarFace(Modifier.size(44.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(stringResource(R.string.star_said), style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
                Text(stringResource(R.string.star_body), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            }
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            MoneyGo(stringResource(R.string.star_give), Modifier, onClick = onOpen)
            MoneyGo(stringResource(R.string.star_no), Modifier, color = c.labelSecondary, onClick = onNo)
        }
    }
}

/** A star with the two eyes of Clavent's face, like the cup of the coffee page. */
@Composable
private fun StarFace(modifier: Modifier = Modifier) {
    val c = Cp.colors
    Canvas(modifier) {
        val u = size.minDimension / UNITS
        val centre = Offset(48f * u, 51f * u)
        val body = Path()
        repeat(POINTS * 2) { i ->
            val reach = if (i % 2 == 0) 40f * u else 22f * u
            val angle = -PI / 2 + i * PI / POINTS
            val x = centre.x + reach * cos(angle).toFloat()
            val y = centre.y + reach * sin(angle).toFloat()
            if (i == 0) body.moveTo(x, y) else body.lineTo(x, y)
        }
        body.close()
        drawPath(body, c.accent)
        drawPath(body, c.accent, style = Stroke(9f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        listOf(40f, 56f).forEach { x -> drawLine(c.onAccent, Offset(x * u, 45f * u), Offset(x * u, 55f * u), 5.5f * u, StrokeCap.Round) }
    }
}

private const val UNITS = 96f
private const val POINTS = 5
