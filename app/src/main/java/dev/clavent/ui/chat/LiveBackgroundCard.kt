package dev.clavent.ui.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.mcp.AgentStatus
import dev.clavent.tools.screen.LivePace
import dev.clavent.tools.screen.LiveTouch
import dev.clavent.tools.screen.LiveTouches
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.LivePalette
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/*
 * M-1 (PLAN §12), redesigned 2026-11-29 (user pick "B + D"): while the agent works on the background display, a
 * draggable mini window opens by itself over the chat (B, user 2026-12-22); its x leaves a "now playing" bar above the
 * composer (D), whose tap brings the window back. A tap on the window opens the frames full screen. Nothing shows while no app runs there, so normal chats pay nothing.
 */

/** True while the background display has an app and the keyboard is closed. */
@Composable
fun liveScreenShown(app: ClaventApp): Boolean {
    val active by app.screenWorkActive.collectAsState()
    if (!active) return false
    val occupied by app.agentScreen.occupied.collectAsState()
    val displayId by app.agentScreen.displayId.collectAsState()
    return ChatLayout.showLivePeek(occupied, displayId, imeVisible())
}

/** The window stays while the keyboard is open: it floats over the conversation. */
@Composable
internal fun liveWindowShown(app: ClaventApp): Boolean {
    val active by app.screenWorkActive.collectAsState()
    if (!active) return false
    val occupied by app.agentScreen.occupied.collectAsState()
    val displayId by app.agentScreen.displayId.collectAsState()
    return ChatLayout.showLiveWindow(occupied, displayId)
}

/** A still screen is polled slowly; while it changes, frames follow the pace of [LivePace]. */
@Composable
internal fun liveFrame(
    app: ClaventApp,
    width: Int,
): Bitmap? {
    val displayId by app.agentScreen.displayId.collectAsState()
    var frame by remember(displayId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(displayId, width) {
        val id = displayId ?: return@LaunchedEffect
        val redraw = Channel<Unit>(Channel.CONFLATED)
        launch {
            LiveTouches.taps.collect { tap ->
                if (tap.display == id) redraw.trySend(Unit)
            }
        }
        launch {
            LiveTouches.changes.collect { display ->
                if (display == id) redraw.trySend(Unit)
            }
        }
        while (currentCoroutineContext().isActive) {
            val drawn = SystemClock.elapsedRealtime()
            frame =
                app.agentScreen.frame(width)?.let { bytes ->
                    withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull() }
                }
            val moved = withTimeoutOrNull(LivePace.IDLE_MS) { redraw.receive() }
            if (moved != null) delay(LivePace.wait(SystemClock.elapsedRealtime() - drawn))
        }
    }
    return frame
}

/** Fit the recorded point to the actual frame, including the letterbox margins on a different display. */
@Composable
internal fun Modifier.liveTouch(
    displayId: Int?,
    frame: Bitmap,
    crop: Boolean = false,
): Modifier {
    if (displayId == null || displayId <= 0) return this
    val progress = remember(displayId) { Animatable(1f) }
    var point by remember(displayId) { mutableStateOf<LiveTouch?>(null) }
    LaunchedEffect(displayId) {
        LiveTouches.taps.collectLatest { tap ->
            val now = SystemClock.elapsedRealtime()
            if (!tap.visibleOn(displayId, now)) return@collectLatest
            point = tap
            val age = (now - tap.time).toInt()
            progress.snapTo(age.toFloat() / LiveTouch.DURATION)
            progress.animateTo(1f, tween(LiveTouch.DURATION.toInt() - age))
            point = null
        }
    }
    return drawWithContent {
        drawContent()
        val tap = point ?: return@drawWithContent
        val scaleX = size.width / frame.width
        val scaleY = size.height / frame.height
        val factor = if (crop) maxOf(scaleX, scaleY) else minOf(scaleX, scaleY)
        val pos = center + Offset((tap.x - 0.5f) * frame.width, (tap.y - 0.5f) * frame.height) * factor
        val p = progress.value
        val unit = minOf(size.minDimension / 16f, 12.dp.toPx())
        drawCircle(LivePalette.tapBase, unit * 0.65f, pos, 1f - p)
        drawCircle(LivePalette.tapCore, unit * 0.4f, pos, 1f - p)
        drawCircle(LivePalette.tapRing, axis(p, 1, unit * 2.6f, unit * 0.8f), pos, 1f - p, style = Stroke(2.dp.toPx()))
    }
}

/** D: the bar above the composer: live thumbnail and what Clavent is doing now; a tap pops out the mini window. */
@Composable
fun LiveRunBar(
    app: ClaventApp,
    onPopOut: () -> Unit,
) {
    if (!liveScreenShown(app)) return
    val frame = liveFrame(app, MAX_SMALL)
    val displayId by app.agentScreen.displayId.collectAsState()
    val step by AgentStatus.status.collectAsState()
    val pip = stringResource(R.string.bg_live_pip)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs)
            .clip(Radius.md).panelFill().hairline(Radius.md, Cp.colors.border)
            .clickable(onClickLabel = pip, onClick = onPopOut)
            .padding(Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(THUMB_WIDTH, THUMB_HEIGHT).clip(Radius.sm).background(Cp.colors.bgModule)) {
            frame?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize().liveTouch(displayId, it, crop = true), contentScale = ContentScale.Crop) }
        }
        Column(Modifier.padding(horizontal = Space.sm).weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StateDot(color = Cp.colors.accent)
                Text(
                    stringResource(R.string.bg_live_title),
                    Modifier.padding(start = Space.xs),
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                step ?: stringResource(R.string.bg_live_working),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(CpIcons.ChevronRight, pip, Modifier.size(18.dp), tint = Cp.colors.labelTertiary)
    }
}

/** B: the draggable mini window over the chat; a tap opens it full screen, × puts it back in the bar. */
@Composable
fun LivePip(
    app: ClaventApp,
    onClose: () -> Unit,
) {
    if (!liveWindowShown(app)) return
    BoxWithConstraints(Modifier.fillMaxSize()) { LiveWindow(app, ChatLayout.liveWindowDp(maxHeight.value.toInt()), onClose) }
}

@Composable
private fun BoxScope.LiveWindow(
    app: ClaventApp,
    sizeDp: Pair<Int, Int>,
    onClose: () -> Unit,
) {
    var enlarged by remember { mutableStateOf(false) }
    val frame = liveFrame(app, if (enlarged) MAX_LARGE else MAX_SMALL)
    val displayId by app.agentScreen.displayId.collectAsState()
    var drag by remember { mutableStateOf(Offset.Zero) }
    val label = stringResource(R.string.bg_live)
    Box(
        Modifier.align(Alignment.TopEnd).padding(Space.sm)
            .offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }
            .size(sizeDp.first.dp, sizeDp.second.dp)
            .clip(Radius.md).background(Cp.colors.bgModule)
            .border(1.5.dp, Cp.colors.accent, Radius.md)
            .pointerInput(Unit) {
                detectDragGestures { change, amount ->
                    change.consume()
                    drag += amount
                }
            }
            .clickable(onClickLabel = label) { enlarged = true },
    ) {
        frame?.let { Image(it.asImageBitmap(), contentDescription = label, Modifier.fillMaxSize().liveTouch(displayId, it, crop = true), contentScale = ContentScale.Crop) }
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StateDot(color = Cp.colors.accent)
            Text(
                stringResource(R.string.bg_live_title),
                Modifier.padding(start = Space.xs).weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CpIconButton(
            CpIcons.Close,
            stringResource(R.string.bg_live_pip_close),
            onClose,
            Modifier.align(Alignment.TopEnd),
            tint = Color.White,
        )
    }
    if (enlarged) LiveEnlarged(app, frame, displayId) { enlarged = false }
}

/** The live screen inside the running job; a tap opens it full screen. */
@Composable
internal fun LiveMini(app: ClaventApp) {
    var enlarged by remember { mutableStateOf(false) }
    val frame = liveFrame(app, if (enlarged) MAX_LARGE else MAX_SMALL)
    val displayId by app.agentScreen.displayId.collectAsState()
    val label = stringResource(R.string.bg_live)
    MiniScreen(label, { enlarged = true }) {
        frame?.let { Image(it.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize().liveTouch(displayId, it, crop = true), contentScale = ContentScale.Crop) }
    }
    if (enlarged) LiveEnlarged(app, frame, displayId) { enlarged = false }
}

/** The frame of [LiveMini], without the screen itself. */
@Composable
internal fun MiniScreen(
    label: String,
    onOpen: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        Modifier.size(MINI_WIDTH, MINI_HEIGHT).clip(Radius.md).background(Cp.colors.bgModule)
            .border(1.4.dp, Cp.colors.borderStrong, Radius.md)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = label },
        content = content,
    )
}

@Composable
private fun LiveEnlarged(
    app: ClaventApp,
    frame: Bitmap?,
    displayId: Int?,
    onClose: () -> Unit,
) {
    val label = stringResource(R.string.bg_live)
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).clickable(onClickLabel = label, onClick = onClose),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            frame?.let {
                Image(it.asImageBitmap(), contentDescription = label, Modifier.fillMaxWidth().weight(1f).padding(Space.sm).liveTouch(displayId, it), contentScale = ContentScale.Fit)
            }
            // 2026-12-06: the strip under the top bar is gone; its "bring to front" and "send back" live here.
            val ctx = LocalContext.current
            val scope = rememberCoroutineScope()
            val agent = app.agentScreen
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(stringResource(R.string.bg_front), {
                    scope.launch {
                        if (agent.bringToFront()) onClose() else Toast.makeText(ctx, R.string.bg_nothing, Toast.LENGTH_SHORT).show()
                    }
                }, Modifier.weight(1f), primary = false)
                CpButton(stringResource(R.string.bg_back), {
                    scope.launch { if (!agent.sendToBack()) Toast.makeText(ctx, R.string.bg_nothing, Toast.LENGTH_SHORT).show() }
                }, Modifier.weight(1f), primary = false)
            }
            Text(stringResource(R.string.bg_live_close), Modifier.padding(Space.md), style = MaterialTheme.typography.labelLarge, color = Color.White)
        }
    }
}

private const val MAX_SMALL = 640
private const val MAX_LARGE = 1080
private val MINI_WIDTH = 104.dp
private val MINI_HEIGHT = 200.dp
private val THUMB_WIDTH = 34.dp
private val THUMB_HEIGHT = 60.dp
