package dev.clavent.tools.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.round

/**
 * Set-of-marks overlay for `screen_capture` (ADR-0056 B1): actionable elements from
 * the latest read are boxed on the screenshot and labelled with their stable
 * `screen_read` ids, so a vision model can name a target ("tap e12") instead of
 * estimating coordinates. Geometry is pure and host-testable; [draw] is the only
 * Android part.
 */
object SetOfMarks {
    /** One mark in image pixels; (labelX, labelY) is the label's top-left corner. */
    data class Mark(
        val id: String,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val labelX: Float,
        val labelY: Float,
    )

    /**
     * Marks for the actionable elements of a read, mapped from screen pixels into
     * image pixels: subtract the crop [regionLeft]/[regionTop] origin, multiply by
     * [scaleX]/[scaleY], then clamp to the image. Elements that end up outside the
     * image (or under 4px in either dimension) and exact duplicate boxes are skipped;
     * at most [maxMarks] marks are returned, in read order.
     */
    fun marks(
        ids: List<String>,
        nodes: List<UiNode>,
        regionLeft: Int,
        regionTop: Int,
        scaleX: Float,
        scaleY: Float,
        imageWidth: Int,
        imageHeight: Int,
        maxMarks: Int = 60,
    ): List<Mark> {
        require(ids.size == nodes.size) { "ids and nodes differ in size" }
        require(scaleX > 0f && scaleX.isFinite() && scaleY > 0f && scaleY.isFinite()) { "scale must be positive" }
        require(imageWidth > 0 && imageHeight > 0) { "image size must be positive" }
        require(maxMarks > 0) { "maxMarks must be positive" }
        if (nodes.isEmpty()) return emptyList()

        val seen = mutableSetOf<String>()
        val result = mutableListOf<Mark>()
        for (index in nodes.indices) {
            if (result.size >= maxMarks) break
            val node = nodes[index]
            if (!(node.clickable || node.longClickable || node.editable || node.scrollable || node.checkable)) continue
            val left = ((node.left - regionLeft) * scaleX).coerceIn(0f, imageWidth.toFloat())
            val top = ((node.top - regionTop) * scaleY).coerceIn(0f, imageHeight.toFloat())
            val right = ((node.right - regionLeft) * scaleX).coerceIn(0f, imageWidth.toFloat())
            val bottom = ((node.bottom - regionTop) * scaleY).coerceIn(0f, imageHeight.toFloat())
            if (right - left < 4f || bottom - top < 4f) continue
            val key = "${left.roundKey()},${top.roundKey()},${right.roundKey()},${bottom.roundKey()}"
            if (!seen.add(key)) continue
            result +=
                Mark(
                    id = ids[index],
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    labelX = left,
                    labelY = top,
                )
        }
        return result
    }

    private fun Float.roundKey(): Int = round(this).toInt()

    /**
     * Draws [marks] on a mutable [bitmap]: red box per mark with a red label chip
     * carrying the element id in white bold text at the box's top-left corner.
     */
    fun draw(
        bitmap: Bitmap,
        marks: List<Mark>,
    ) {
        if (marks.isEmpty()) return
        val canvas = Canvas(bitmap)
        val shortest = minOf(bitmap.width, bitmap.height).toFloat()
        val strokeWidth = maxOf(2f, shortest * 0.004f)
        val boxPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                this.strokeWidth = strokeWidth
                color = Color.RED
            }
        val textPaint =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = maxOf(14f, shortest * 0.028f)
                typeface = Typeface.DEFAULT_BOLD
            }
        val chipPaint = Paint().apply { color = Color.RED }
        val metrics = textPaint.fontMetrics
        val textHeight = metrics.descent - metrics.ascent
        for (mark in marks) {
            canvas.drawRect(mark.left, mark.top, mark.right, mark.bottom, boxPaint)
            val textWidth = textPaint.measureText(mark.id)
            val chipRight = minOf(mark.labelX + textWidth + strokeWidth * 2, bitmap.width.toFloat())
            val chipBottom = minOf(mark.labelY + textHeight + strokeWidth, bitmap.height.toFloat())
            canvas.drawRect(mark.labelX, mark.labelY, chipRight, chipBottom, chipPaint)
            canvas.drawText(mark.id, mark.labelX + strokeWidth, mark.labelY - metrics.ascent + strokeWidth / 2, textPaint)
        }
    }
}
