package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlin.math.roundToInt

/**
 * A6: when to back an accessibility read up with on-device OCR (ADR-0021), and how OCR tap coordinates
 * survive a scaled capture. The fallback only fires when the tree has nothing usable and the screen has
 * no password field; a protected (FLAG_SECURE) screenshot simply keeps the tree text — never a bypass.
 */
object ScreenOcrFallback {
    fun inRegion(
        lines: List<OcrLine>,
        region: Crop?,
    ): List<OcrLine> =
        if (region == null) {
            lines
        } else {
            lines.filter {
                it.centerX in region.x until region.x + region.width && it.centerY in region.y until region.y + region.height
            }
        }

    fun unavailable(tree: String): String = "No usable accessibility controls. Local OCR could not capture the screen. Ask the user before continuing.\n" + tree

    fun textResult(lines: List<OcrLine>) =
        ToolResult(
            "Local screen OCR. Coordinates are screen pixels. If no text is found, use screen_read or ask the user.\n" +
                untrusted("screen", OcrRender.render(lines)),
            Effect.NO_CHANGE,
        )

    fun shouldUse(nodes: List<UiNode>): Boolean = nodes.none(UiNode::useful) && nodes.none { it.password }

    /**
     * OCR centers re-expressed in [toWidth]×[toHeight] pixels, so a scaled capture (background frame)
     * still yields the screen pixels `screen_tap` takes. Unchanged when the sizes match or a size is bad.
     */
    fun scaled(
        lines: List<OcrLine>,
        fromWidth: Int,
        fromHeight: Int,
        toWidth: Int,
        toHeight: Int,
    ): List<OcrLine> {
        val badSize = listOf(fromWidth, fromHeight, toWidth, toHeight).any { it <= 0 }
        val sameSize = fromWidth == toWidth && fromHeight == toHeight
        return if (badSize || sameSize) {
            lines
        } else {
            val scaleX = toWidth.toDouble() / fromWidth
            val scaleY = toHeight.toDouble() / fromHeight
            lines.map { line ->
                OcrLine(line.text, (line.centerX * scaleX).roundToInt(), (line.centerY * scaleY).roundToInt())
            }
        }
    }
}

/**
 * The `screen_read` text: [treeText] normally; when the tree is blind here, OCR text in the same
 * `<untrusted source="screen">` wrap. Any screenshot failure (too frequent, protected window) keeps the
 * tree text with a diagnostic — FLAG_SECURE content is never read around the platform's block.
 */
suspend fun textOrOcr(
    service: PhoneAccessibilityService,
    session: ScreenSession,
    read: ScreenSession.Read,
    treeText: String,
): String {
    // A10: a latched FLAG_SECURE package never falls back to OCR; a fresh error 6 latches it here.
    if (session.isSecureLatched(read.packageName)) return PROTECTED_SCREEN_TEXT
    if (!ScreenOcrFallback.shouldUse(read.nodes)) return treeText
    val shot = service.screenshot()
    session.latchOnProtectedShot(read.packageName, shot)
    val ok = shot as? PhoneAccessibilityService.Shot.Ok
    return if (shot is PhoneAccessibilityService.Shot.Error && shot.code == ScreenSession.FLAG_SECURE_CODE) {
        PROTECTED_SCREEN_TEXT
    } else if (ok == null) {
        ScreenOcrFallback.unavailable(treeText)
    } else {
        val metrics = service.resources.displayMetrics
        val lines =
            ScreenOcrFallback.scaled(
                recognize(ok.bitmap),
                ok.bitmap.width,
                ok.bitmap.height,
                metrics.widthPixels,
                metrics.heightPixels,
            )
        session.recordVisual(read, lines)
        OCR_FALLBACK_NOTE + untrusted("screen", OcrRender.render(lines))
    }
}

private const val OCR_FALLBACK_NOTE =
    "The accessibility tree was empty here, so this is OCR text instead (tap coordinates are screen pixels).\n"
