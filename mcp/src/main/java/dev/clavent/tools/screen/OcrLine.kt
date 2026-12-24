package dev.clavent.tools.screen

/** One recognized OCR line with its center (extracted from OcrRender.kt, G2/A1). */
data class OcrLine(val text: String, val centerX: Int, val centerY: Int)
