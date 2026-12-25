package dev.clavent.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** A soft light behind the page: where it stands and how far it reaches, as shares of the page's width and height. */
class Light(
    val color: Color,
    val x: Float,
    val y: Float,
    val reach: Float,
)

/** What a glass look adds (ADR-0121): coloured light behind the page and panels it shines through. */
class Glass(
    val lights: List<Light>,
    /** The panel's own fill, from its lit top to its bottom. */
    val top: Color,
    val bottom: Color,
    /** The edge, bright where the light falls on it. */
    val edgeLit: Color,
    val edge: Color,
)

/** The page everything stands on. */
@Composable
fun Modifier.page(): Modifier = page(Looks.style, Cp.colors)

fun Modifier.page(
    style: LookStyle,
    c: CpColors,
): Modifier {
    val glass = style.glass(c.isDark) ?: return background(c.bgBase)
    return drawWithCache {
        // Brushes are kept until the size changes, so scrolling costs three plain fills.
        val brushes =
            glass.lights.map {
                Brush.radialGradient(
                    listOf(it.color, it.color.copy(alpha = it.color.alpha * 0.45f), Color.Transparent),
                    center = Offset(size.width * it.x, size.height * it.y),
                    radius = maxOf(size.width * it.reach, 1f),
                )
            }
        onDrawBehind {
            drawRect(c.bgBase)
            brushes.forEach { drawRect(it) }
        }
    }
}

/** A panel's fill; clip to its shape first. */
@Composable
fun Modifier.panelFill(): Modifier {
    val glass = Looks.style.glass(Cp.colors.isDark) ?: return background(Cp.colors.bgLayer1)
    return background(Brush.verticalGradient(listOf(glass.top, glass.bottom)))
}

/** The line round a panel, for the looks that draw one. */
@Composable
fun Modifier.panelLine(shape: Shape): Modifier {
    val glass = Looks.style.glass(Cp.colors.isDark)
    return when {
        glass != null -> border(1.dp, Brush.verticalGradient(listOf(glass.edgeLit, glass.edge)), shape)
        Looks.style.drawn -> border(Hairline, Cp.colors.border, shape)
        else -> this
    }
}

/** A drawing whose words may [rubOut] the lines behind them. */
@Composable
fun Modifier.rubOutLayer(): Modifier =
    if (Looks.style.glass(Cp.colors.isDark) == null) this else graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)

/** Clears what the drawing has behind these words, down to the page; inside a [rubOutLayer]. */
@Composable
fun Modifier.rubOut(): Modifier =
    if (Looks.style.glass(Cp.colors.isDark) == null) background(Cp.colors.bgBase) else drawBehind { drawRect(Color.Black, blendMode = BlendMode.Clear) }

/** What stands on the page without a panel of its own: solid ground, or nothing where the page carries light. */
val pageGround: Color @Composable get() = if (Looks.style.glass(Cp.colors.isDark) == null) Cp.colors.bgBase else Color.Transparent
