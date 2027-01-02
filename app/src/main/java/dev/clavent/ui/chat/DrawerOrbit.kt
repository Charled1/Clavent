package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.clavent.R
import dev.clavent.engine.CrewState
import dev.clavent.engine.StartArea
import dev.clavent.quick.ClaventMascotView
import dev.clavent.ui.home.AreaHue
import dev.clavent.ui.home.hueColor
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlin.math.sqrt

/** A place the drawer leads to: [value] is what is so there now, [badge] how many things wait. */
internal class DrawerPlace(
    val icon: ImageVector,
    val label: String,
    val hue: AreaHue,
    val value: String? = null,
    val badge: Int = 0,
    /** The area of the first opening this place belongs to. */
    val area: StartArea? = null,
    /** Steps back once the user has picked areas; it cannot be picked itself. */
    val later: Boolean = false,
    val onClick: () -> Unit,
)

/** The menu's first places and those that wait: a place the user did not pick is never gone, only lower. */
internal fun menuOrder(
    all: List<DrawerPlace>,
    crew: CrewState,
): Pair<List<DrawerPlace>, List<DrawerPlace>> = all.partition { p -> crew.areas.isEmpty() || (p.area?.let(crew::shows) ?: !p.later) }

private val ROW = 48.dp
private val FACE = 92.dp
private val AREA = 38.dp

/** How far the orbit reaches to the side. */
private const val REACH = 96f

/** The orbit is a little taller than its rows, so the first and the last do not stand under the face. */
private const val TALLER = 1.12f

/** How far right of the face's middle the [index]th of [count] rows begins, in dp. */
internal fun orbitX(
    index: Int,
    count: Int,
): Float {
    val from = (index + 0.5f - count / 2f) / (count / 2f * TALLER)
    return REACH * sqrt(1f - from * from)
}

/** Half of the home page's universe: the personal agent at the edge, the areas on its orbit. */
@Composable
internal fun DrawerOrbit(
    places: List<DrawerPlace>,
    waiting: Int,
    open: Boolean,
    onAgent: () -> Unit,
) {
    val c = Cp.colors
    val glow = c.accent
    val line = c.borderStrong
    val tall = ROW * places.size
    Box(
        Modifier.fillMaxWidth().height(tall).drawBehind {
            val middle = Offset((FACE / 2).toPx(), size.height / 2f)
            val far = REACH.dp.toPx()
            val high = size.height / 2f * TALLER
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.22f), Color.Transparent), middle, far), far, middle)
            // Its ends fade out: the rest of the orbit lies outside the drawer.
            val stroke = Brush.verticalGradient(0f to Color.Transparent, 0.2f to line, 0.8f to line, 1f to Color.Transparent, startY = 0f, endY = size.height)
            drawArc(stroke, -90f, 180f, false, Offset(middle.x - far, middle.y - high), Size(far * 2f, high * 2f), style = Stroke(1.dp.toPx()))
        },
    ) {
        Column(
            Modifier.align(Alignment.CenterStart).width(FACE).clip(Radius.lg).clickable(role = Role.Button, onClick = onAgent),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box {
                AndroidView({ ClaventMascotView(it) }, Modifier.size(FACE).then(if (open) Modifier.border(2.dp, c.accent, CircleShape) else Modifier))
                if (waiting > 0) Count(waiting, Modifier.align(Alignment.TopEnd).padding(end = Space.xs, top = Space.xs))
            }
            Text(
                stringResource(R.string.thread_personal_agent),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = c.labelPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        places.forEachIndexed { i, p ->
            val start = FACE / 2 + orbitX(i, places.size).dp - AREA / 2
            Row(
                Modifier.offset(y = ROW * i).padding(start = start).fillMaxWidth().height(ROW).clip(CircleShape)
                    .clickable(role = Role.Button, onClick = p.onClick),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                Box(Modifier.size(AREA).background(c.bgLayer2, CircleShape).border(1.dp, hueColor(p.hue).copy(alpha = 0.45f), CircleShape), Alignment.Center) {
                    Icon(p.icon, null, Modifier.size(19.dp), tint = hueColor(p.hue))
                }
                Column(Modifier.weight(1f)) {
                    Text(p.label, style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    p.value?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                if (p.badge > 0) Count(p.badge, Modifier.padding(end = Space.sm))
            }
        }
    }
}

/** The places used less often: named in one line, and two by two once it is opened. */
@Composable
internal fun DrawerMore(
    places: List<DrawerPlace>,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
) {
    val c = Cp.colors
    val toggle = stringResource(if (open) R.string.drawer_apps_collapse else R.string.drawer_apps_expand)
    Column(Modifier.fillMaxWidth().padding(top = Space.md).clip(Radius.lg).panelFill().panelLine(Radius.lg)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = toggle) { onOpen(!open) }.heightIn(min = Space.touch).padding(horizontal = Space.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                if (open) stringResource(R.string.drawer_apps_title) else places.joinToString(", ") { it.label },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val waiting = places.sumOf { it.badge }
            if (!open && waiting > 0) Count(waiting)
            Icon(CpIcons.ChevronDown, toggle, Modifier.size(18.dp).rotate(if (open) 180f else 0f), tint = c.labelTertiary)
        }
        if (open) {
            places.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs)) {
                    pair.forEach { Place(it, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(Space.xs))
        }
    }
}

@Composable
internal fun Place(
    p: DrawerPlace,
    modifier: Modifier,
) {
    Row(
        modifier.clip(Radius.md).clickable(role = Role.Button, onClick = p.onClick).heightIn(min = Space.touch).padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(p.icon, null, Modifier.size(18.dp), tint = hueColor(p.hue))
        Text(p.label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (p.badge > 0) Count(p.badge)
    }
}

@Composable
internal fun Count(
    n: Int,
    modifier: Modifier = Modifier,
) = Text(
    n.toString(),
    modifier.clip(CircleShape).background(Cp.colors.accent).padding(horizontal = Space.sm, vertical = Space.xxs),
    style = MaterialTheme.typography.labelSmall,
    color = Cp.colors.onAccent,
)

/** Where the chats begin, with the way to a new one. */
@Composable
internal fun ChatsHead(onNew: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = Space.sm, top = Space.md), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.history_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)
        Row(
            Modifier.clip(CircleShape).background(Cp.colors.accentSoft).clickable(role = Role.Button, onClick = onNew).heightIn(min = 40.dp).padding(horizontal = Space.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Icon(CpIcons.Plus, null, Modifier.size(16.dp), tint = Cp.colors.accentText)
            Text(stringResource(R.string.chat_new), style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText)
        }
    }
}
