package dev.clavent.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.brain.Motion
import dev.clavent.crew.CrewInk
import dev.clavent.ui.chat.drawCompanion
import java.time.LocalDate

/** The Clavent launch animation runs at most once a day and can be skipped. */
object ClaventSplash {
    const val TOTAL_MS = 900L
    private const val STAR_MS = 500f
    private const val NAME_FROM = 500f
    private const val NAME_TO = 750f

    fun shouldShow(
        last: LocalDate?,
        today: LocalDate,
        coldStart: Boolean,
        animationsOff: Boolean,
    ): Boolean = coldStart && !animationsOff && last != today

    /** Brightness of each star (0..1) at [ms]; each takes a third of the star phase. */
    fun stars(ms: Long): List<Float> = (0 until 3).map { i -> axis(ms * 3f, STAR_MS, 1f, origin = i * STAR_MS, clip = true) }

    fun name(ms: Long): Float = axis(ms, NAME_TO - NAME_FROM, 1f, origin = NAME_FROM, clip = true)

    /** The whole splash's opacity: solid, then fading into the chat. */
    fun veil(ms: Long): Float = axis(ms, TOTAL_MS - NAME_TO, 0f, 1f, NAME_TO, clip = true)
}

@Composable
fun ClaventSplashOverlay(onDone: () -> Unit) {
    var ms by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        while (ms < ClaventSplash.TOTAL_MS) withFrameMillis { ms = it - start }
        onDone()
    }
    val label = stringResource(R.string.splash_name)
    Box(
        Modifier.fillMaxSize().alpha(ClaventSplash.veil(ms)).background(CrewInk.ink)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDone)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        val progress = (ms / 500f).coerceIn(0f, 1f)
        val wing = remember { Path() }
        Canvas(Modifier.fillMaxWidth().height(120.dp).alpha((progress * 3).coerceAtMost(1f))) {
            val lift = (1f - progress) * (1f - progress)
            drawCompanion(
                wing,
                center + Offset(0f, size.height * 0.22f * lift),
                size.height * (1f - 0.4f * lift),
                progress * 0.16f,
                flap = Motion.wave(progress * 6.28f) * 10f,
            )
        }
        Text(
            label,
            Modifier.offset(y = 72.dp).alpha(ClaventSplash.name(ms)),
            color = CrewInk.bone,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}
