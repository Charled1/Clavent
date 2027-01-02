package dev.clavent.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.crew.AgentFace
import dev.clavent.crew.CREW_WORDS
import dev.clavent.crew.CrewInk
import dev.clavent.crew.FACE_ROW
import dev.clavent.crew.feathers
import dev.clavent.crew.quietMotion
import dev.clavent.crew.wings
import dev.clavent.ledger.HomeStory
import dev.clavent.ledger.LedgerData
import dev.clavent.ledger.LedgerEntry
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.delay

/** What the face says, already in words. */
internal data class HeroUi(
    val greeting: String,
    val story: HomeStory?,
    /** Agents with work under way this moment. */
    val working: Set<String> = emptySet(),
)

/** The drawing is made for a page this wide; everything on it grows and shrinks with the real one. */
private const val PAGE = 390f
private val FACE_TOP = 100.dp

/** Clavent's face: the wings open behind it, and inside it says what was really done. Every line is a line of the record. */
@Composable
internal fun HomeHero(
    ui: HeroUi,
    onAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(64.dp)
    Box(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(430.dp)) {
            val s = size.width / PAGE
            drawCircle(CrewInk.sun, SUN * s, Offset(size.width / 2f, SUN_AT * s))
            wings(2f * s, 0f, 388f * s, 0f, WING * s, CrewInk.wing)
            feathers(2f * s, 0f, WING * s, mirrored = false)
            feathers(388f * s, 0f, WING * s, mirrored = true)
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 34.dp, end = 34.dp, top = FACE_TOP).background(CrewInk.ink, shape).border(8.dp, CrewInk.wing, shape)
                .padding(horizontal = 24.dp).padding(top = 30.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Eyes()
            Text(
                said(ui),
                Modifier.padding(top = Space.lg, bottom = Space.sm).semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
                color = CrewInk.bone,
                textAlign = TextAlign.Center,
            )
            ui.story?.lines?.forEachIndexed { i, e -> Told(e, e.who in ui.working, last = i == ui.story.lines.lastIndex) }
            if (ui.story != null && ui.story.done > 0) {
                Text(
                    pluralStringResource(R.plurals.hero_all, ui.story.done, ui.story.done),
                    Modifier.clickable(role = Role.Button, onClick = onAll).heightIn(min = Space.touch).wrapContentHeight(),
                    style = MaterialTheme.typography.labelLarge,
                    color = CrewInk.bone,
                    textDecoration = TextDecoration.Underline,
                )
            } else {
                Text(
                    stringResource(if (ui.story == null) R.string.hero_reading else R.string.hero_calm_note),
                    Modifier.padding(bottom = Space.xl),
                    style = MaterialTheme.typography.bodyMedium,
                    color = CrewInk.dim,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private const val SUN = 170f
private const val SUN_AT = 235f
private const val WING = 0.98f

@Composable
private fun said(ui: HeroUi) =
    buildAnnotatedString {
        val s = ui.story
        if (s == null || s.done == 0) {
            append(ui.greeting)
            return@buildAnnotatedString
        }
        append(stringResource(if (s.night) R.string.hero_night else R.string.hero_day))
        append("\n")
        withStyle(SpanStyle(color = CrewInk.eye)) { append(pluralStringResource(R.plurals.hero_done, s.done, s.done)) }
    }

/** The two lit eyes: they blink now and then, and stay open where animations are off. */
@Composable
internal fun Eyes(small: Boolean = false) {
    val tall = if (small) 34.dp else 52.dp
    val still = quietMotion()
    var shut by remember { mutableStateOf(false) }
    LaunchedEffect(still) {
        while (!still) {
            delay(OPEN_MS)
            shut = true
            delay(SHUT_MS)
            shut = false
        }
    }
    Row(Modifier.height(tall), horizontalArrangement = Arrangement.spacedBy(if (small) 40.dp else 56.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(2) { Box(Modifier.width(if (small) 12.dp else 18.dp).height(if (shut) 6.dp else tall).background(CrewInk.eye, RoundedCornerShape(9.dp))) }
    }
}

private const val OPEN_MS = 4_600L
private const val SHUT_MS = 130L

@Composable
private fun Told(
    e: LedgerEntry,
    working: Boolean,
    last: Boolean,
) {
    val res = LocalContext.current.resources
    val name = CREW_WORDS[e.who]?.let { stringResource(it.name) } ?: stringResource(R.string.app_name_short)
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        AgentFace(e.who, FACE_ROW, moving = working)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = CrewInk.dim)
            Text(LedgerData.detail(e) ?: LedgerData.words(e, res), style = MaterialTheme.typography.bodyMedium, color = CrewInk.bone, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    if (!last) HorizontalDivider(color = CrewInk.line)
}
