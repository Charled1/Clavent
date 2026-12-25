package dev.clavent.tools.screen

import kotlin.math.abs

// OcrLine lives in :mcp (same package, G2/A1).

object OcrRender {
    /** OCR lines, deduplicated and sorted top-to-bottom, as the tool's text result. */
    fun render(
        lines: List<OcrLine>,
        maxChars: Int = 12_000,
    ): String {
        val clean = lines.filter { it.text.isNotBlank() }

        // ML Kit can report the same text twice (block + line). Keep the first of a ±10px cluster.
        val unique = mutableListOf<OcrLine>()
        for (line in clean) {
            val duplicate =
                unique.any { kept ->
                    kept.text == line.text &&
                        abs(kept.centerX - line.centerX) <= 10 &&
                        abs(kept.centerY - line.centerY) <= 10
                }
            if (!duplicate) unique.add(line)
        }

        val sorted = unique.sortedWith(compareBy<OcrLine> { it.centerY }.thenBy { it.centerX })
        if (sorted.isEmpty()) return "(no text found on screen)"

        val out = StringBuilder()
        var omitted = 0
        for (i in sorted.indices) {
            val line = sorted[i]
            val rendered = "\"${line.text}\" @${line.centerX},${line.centerY}"
            if (out.length + rendered.length + 1 > maxChars) {
                omitted = sorted.size - i
                break
            }
            if (out.isNotEmpty()) out.append('\n')
            out.append(rendered)
        }
        if (omitted > 0) {
            if (out.isNotEmpty()) out.append('\n')
            out.append("… ($omitted more lines)")
        }
        return out.toString()
    }
}
