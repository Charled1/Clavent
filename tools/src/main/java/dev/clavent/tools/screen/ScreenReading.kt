package dev.clavent.tools.screen

import android.graphics.Bitmap
import android.graphics.Point
import android.hardware.display.DisplayManager
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Bundled on-device OCR (ADR-0021). A failed recognition is reported as no text, not as a model call.
 * Public since the :tools extraction (G2/A1): LabReader/MediaTools in :app OCR through it.
 */
suspend fun recognize(bitmap: Bitmap): List<OcrLine> {
    val client = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    return try {
        suspendCancellableCoroutine { cont ->
            client.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    if (!cont.isActive) return@addOnSuccessListener
                    val lines =
                        text.textBlocks.flatMap { it.lines }.mapNotNull { line ->
                            val box = line.boundingBox ?: return@mapNotNull null
                            OcrLine(line.text.trim(), box.centerX(), box.centerY())
                        }
                    cont.resume(lines) { _ -> }
                }
                .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) { _ -> } }
        }
    } finally {
        client.close()
    }
}

internal suspend fun readCaptureText(
    frame: Bitmap,
    session: ScreenSession,
    before: ScreenSession.Read,
    service: PhoneAccessibilityService,
    args: Args?,
): ToolResult {
    val displayId = service.display
    val display = service.getSystemService(DisplayManager::class.java).getDisplay(displayId)
    val size = Point(frame.width, frame.height)
    @Suppress("DEPRECATION")
    display?.getRealSize(size)
    val crop = args?.let { Crop.of(it.int("x"), it.int("y"), it.int("width"), it.int("height"), size.x, size.y) }
    if (crop == null && args != null && listOf("x", "y", "width", "height").any { args.int(it) != null }) {
        return ToolResult("The requested region is outside the screen.", Effect.FAILED)
    }
    val lines = ScreenOcrFallback.scaled(recognize(frame), frame.width, frame.height, size.x, size.y)
    if (displayId != service.display || session.isSecureLatched(before.packageName)) {
        return ToolResult("Screen changed while reading. Use screen_read again.", Effect.NO_CHANGE)
    }
    val visible = ScreenOcrFallback.inRegion(lines, crop)
    session.recordVisual(before, visible)
    return ScreenOcrFallback.textResult(visible)
}
