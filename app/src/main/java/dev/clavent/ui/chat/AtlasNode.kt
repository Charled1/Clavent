package dev.clavent.ui.chat

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException

/** One app on the map, with its kind as an emoji, its launcher icon and that icon's own colour. */
internal class AtlasNode(val app: AppAtlas.App, val emoji: String, val icon: ImageBitmap?, val light: Color? = null)

private const val SAMPLE = 12
private const val LEAST_COLOUR = 0.25f

/** The colour a logo is remembered by: its strong colours averaged. Null for a grey one. */
internal fun lightOf(icon: Bitmap): Color? {
    val small = Bitmap.createScaledBitmap(icon, SAMPLE, SAMPLE, true)
    val hsv = FloatArray(3)
    var red = 0f
    var green = 0f
    var blue = 0f
    var sum = 0f
    for (x in 0 until SAMPLE) {
        for (y in 0 until SAMPLE) {
            val p = small.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val weight = hsv[1] * hsv[2] * android.graphics.Color.alpha(p) / 255f
            if (hsv[1] < LEAST_COLOUR) continue
            red += android.graphics.Color.red(p) * weight
            green += android.graphics.Color.green(p) * weight
            blue += android.graphics.Color.blue(p) * weight
            sum += weight * 255f
        }
    }
    return if (sum < 1f) null else Color(red / sum, green / sum, blue / sum)
}

/**
 * [loadNodes] execution without the crash: a loading failure shows the empty fallback (no map)
 * instead of propagating.
 */
internal fun loadNodesOrEmpty(load: () -> List<AtlasNode>): List<AtlasNode> =
    runCatching(load).getOrElse { failure ->
        if (failure is CancellationException || failure is Error) throw failure
        DiagLog.error("atlas", "nodes failed to load; showing no map", failure)
        emptyList()
    }
