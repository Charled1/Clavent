package dev.clavent.ui.chat

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Rows of example prompts that drift slowly sideways (still when the system turns animations off). A tap only prefills. */
@Composable
fun IdeaChips(
    rows: List<List<Idea>>,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val animate = remember { animationsOn(context) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        rows.forEachIndexed { i, row ->
            val scroll = rememberScrollState()
            var held by remember { mutableStateOf(false) }
            if (animate) {
                LaunchedEffect(row) {
                    // A few px per frame through dispatchRawDelta: the row is never "scrolling", so a tap lands on the chip
                    // instead of only stopping the drift. Speed is per second (same pace at 60 and 120 Hz); each row has its
                    // own pace and starting side.
                    val speed = 30f + i * 12f
                    var dir = if (i % 2 == 0) 1f else -1f
                    if (dir < 0) scroll.scrollTo(scroll.maxValue)
                    delay(1_500)
                    var last = 0L
                    while (true) {
                        if (held) {
                            // Under a finger: wait without asking for frames.
                            snapshotFlow { held }.first { !it }
                            last = 0L
                        }
                        val now = withFrameNanos { it }
                        val dt = if (last == 0L) 0L else now - last
                        last = now
                        if (dt == 0L || scroll.isScrollInProgress) continue
                        if (scroll.dispatchRawDelta(dir * driftDelta(speed, dt)) == 0f) {
                            delay(1_500)
                            dir = -dir
                            last = 0L
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .pointerInput(Unit) {
                        // Hold still under a finger, so the chip being tapped does not slide away.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            held = true
                            waitForUpOrCancellation(PointerEventPass.Initial)
                            held = false
                        }
                    }.horizontalScroll(scroll).padding(PaddingValues(horizontal = Space.lg)),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) { row.forEach { IdeaChip(it, onPick) } }
        }
    }
}

@Composable
private fun IdeaChip(
    idea: Idea,
    onPick: (String) -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.heightIn(min = Space.touch).clip(androidx.compose.foundation.shape.RoundedCornerShape(percent = 50)).panelFill().panelLine(androidx.compose.foundation.shape.RoundedCornerShape(percent = 50))
            .clickable(role = Role.Button, onClickLabel = idea.text) { onPick(idea.text) }
            .padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        val icon = appIcon(idea.packageName)
        if (icon != null) {
            Image(icon, null, Modifier.size(20.dp).clip(Radius.sm))
        } else if (idea.packageName != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.size(20.dp)) // the app icon is still loading
        } else {
            Icon(CpIcons.Sliders, null, Modifier.size(20.dp), tint = c.labelSecondary)
        }
        Text(idea.text, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary, maxLines = 1)
    }
}

/** The app's real launcher icon, loaded off the main thread; null for system actions or while loading. */
@Composable
private fun appIcon(packageName: String?): ImageBitmap? {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value =
            packageName?.let { pkg ->
                withContext(Dispatchers.IO) {
                    runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(48, 48).asImageBitmap() }.getOrNull()
                }
            }
    }
    return icon
}

/** Pixels to move for one frame of [frameNanos]; a long gap (resume, jank) counts as at most 100 ms. */
internal fun driftDelta(
    speedPxPerSec: Float,
    frameNanos: Long,
): Float = speedPxPerSec * frameNanos.coerceAtMost(100_000_000L) / 1_000_000_000f

private fun animationsOn(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
