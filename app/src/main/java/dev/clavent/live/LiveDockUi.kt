package dev.clavent.live

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.chat.liveTouch
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space

/** An approval card as the strip shows it. */
data class LiveCardUi(val id: Int, val tool: String, val title: String, val detail: String, val must: Boolean = false) {
    /** Money and the lock: only the fingerprint says yes. */
    val finger get() = ApprovalLook.needsBiometric(ApprovalLook.kind(tool))
}

class LiveDockActs(
    val act: (LiveAct) -> Unit = {},
    val mute: () -> Unit = {},
    val allow: (LiveCardUi) -> Unit = {},
    val deny: (LiveCardUi) -> Unit = {},
    /** Where "now" is in the strip's own window. */
    val now: (Offset) -> Unit = {},
)

/** The strip over other apps: time, what is happening, and one or two things to do about it. */
@Composable
internal fun LiveDockUi(
    view: LiveView,
    card: LiveCardUi?,
    wide: Boolean,
    acts: LiveDockActs,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val shape = RoundedCornerShape(30.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(c.bgLayer1).border(1.dp, c.border, shape)
            .padding(horizontal = Space.lg, vertical = Space.md),
    ) {
        LiveStrip(
            view.tape, view.at - STRIP_MS, view.at, stringResource(R.string.live_strip),
            now = view.phase == LivePhase.LIVE, onNow = acts.now,
        )
        if (card != null && view.phase != LivePhase.ENDED) CardFace(card, acts) else Face(liveFace(view, wide), view.muted, acts)
    }
}

@Composable
private fun Face(
    face: LiveFace,
    muted: Boolean,
    acts: LiveDockActs,
) {
    val title = face.step.ifBlank { stringResource(face.title) }
    val sub =
        when {
            face.words.isBlank() -> face.sub?.let { stringResource(it) }.orEmpty()
            face.yours -> stringResource(R.string.live_you_said, face.words)
            else -> face.words
        }
    if (face.big) {
        Column(Modifier.padding(top = Space.sm).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
            Text(sub, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        }
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            face.acts.forEachIndexed { i, act -> CpButton(stringResource(act.label), { acts.act(act) }, primary = i == 0 && face.acts.size > 1) }
        }
        return
    }
    Row(Modifier.padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (face.mic) {
            CpIconButton(
                CpIcons.Mic, stringResource(if (muted) R.string.live_mic_on else R.string.live_mic_off), acts.mute,
                tint = if (muted) Cp.colors.bgBase else Cp.colors.labelPrimary,
                container = if (muted) Cp.colors.warn else Cp.colors.bgModule,
                visibleSize = 44.dp,
            )
        }
        face.acts.forEachIndexed { i, act ->
            CpButton(stringResource(act.label), { acts.act(act) }, primary = i == 0 && (act == LiveAct.GIVE_BACK || act == LiveAct.TO_FRONT))
        }
    }
}

@Composable
private fun CardFace(
    card: LiveCardUi,
    acts: LiveDockActs,
) {
    Column(Modifier.padding(top = Space.sm).semantics { liveRegion = LiveRegionMode.Assertive }) {
        Text(card.title, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
        Text(
            card.detail,
            Modifier.padding(top = Space.xs).heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary,
        )
        if (card.finger || card.must) {
            Text(
                stringResource(if (card.finger) R.string.live_card_finger else R.string.live_card_tap), Modifier.padding(top = Space.sm),
                style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn,
            )
        }
        Row(Modifier.padding(top = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(if (card.finger) R.string.live_card_print else R.string.live_card_yes), { acts.allow(card) }, Modifier.weight(1f))
            CpButton(stringResource(R.string.live_card_no), { acts.deny(card) }, primary = false)
        }
    }
}

/** The end of the dock to its "now", where the thread to the picture hangs. */
private fun stemEnd(screenDp: Int) = (Space.lg + (screenDp.dp - 20.dp - Space.lg * 2) * (1 - NOW_SHARE))

/** The background screen in small, hanging on the strip by its thread. A tap enlarges it. */
@Composable
internal fun LivePip(
    frame: Bitmap?,
    displayId: Int?,
    wide: Boolean,
    onTap: () -> Unit,
) {
    val hand = liveHand
    val shape = RoundedCornerShape(18.dp)
    val label = stringResource(if (wide) R.string.live_pip_small else R.string.live_pip_big)
    Column(horizontalAlignment = Alignment.End) {
        Box(
            Modifier.width(if (wide) 270.dp else 122.dp).height(if (wide) 504.dp else 228.dp)
                .clip(shape).background(Cp.colors.bgModule).border(3.dp, hand, shape)
                .clickable(role = Role.Button, onClick = onTap).semantics { contentDescription = label },
        ) {
            frame?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().liveTouch(displayId, it, crop = true), contentScale = ContentScale.Crop) }
        }
        Canvas(Modifier.padding(end = stemEnd(LocalConfiguration.current.screenWidthDp)).size(3.dp, STEM)) { drawRect(hand) }
    }
}

internal val STEM = 22.dp
private const val STRIP_MS = 16_000L
