package dev.clavent.budget.ui

import androidx.compose.ui.graphics.Color
import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Kind
import dev.clavent.budget.db.CategoryRow

/**
 * Glyph and color for a category chip/avatar. The app draws its own icon set and has no material-icons artifact, so a
 * category wears an emoji glyph (as GroupRow's leading glyph does) on its stored color.
 */
object CategoryStyle {
    private val GLYPHS =
        mapOf(
            "home" to "🏠",
            "food" to "🍽️",
            "grocery" to "🛒",
            "transport" to "🚌",
            "shopping" to "🛍️",
            "pharmacy" to "💊",
            "phone" to "📱",
            "bank" to "🏦",
            "fun" to "🎉",
            "health" to "🩺",
            "invest" to "📈",
            "saving" to "🐷",
            "income" to "💰",
            "other" to "🏷️",
        )

    private val PALETTE =
        listOf(0xFFE4572E, 0xFF4FC3F7, 0xFF66BB6A, 0xFFAB47BC, 0xFFF2A541, 0xFF5C6BC0, 0xFF26A69A, 0xFFEC407A).map { Color(it) }

    data class Style(val glyph: String, val color: Color)

    fun of(
        name: String,
        kind: Kind,
        categories: List<CategoryRow>,
    ): Style {
        if (kind == Kind.TRANSFER) return Style("↔", Color(0xFF589EA8))
        val key = SuggestionRules.fold(name.trim())
        val row = categories.firstOrNull { SuggestionRules.fold(it.name.trim()) == key }
        if (row != null && row.icon != "other") return Style(GLYPHS[row.icon] ?: GLYPHS.getValue("other"), Color(row.color))
        val glyph =
            when (kind) {
                Kind.INCOME -> GLYPHS.getValue("income")
                Kind.INVEST -> GLYPHS.getValue("invest")
                Kind.SAVING -> GLYPHS.getValue("saving")
                else -> GLYPHS.getValue("other")
            }
        return Style(glyph, PALETTE[Math.floorMod(key.hashCode(), PALETTE.size)])
    }
}
