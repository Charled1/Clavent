package dev.clavent.budget.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.ui.theme.Space

/** The Budget screen's add button (its menu holds manual, receipt and voice) and the room the lists leave under it. */
object BudgetFab {
    private val ADD = 56.dp
    val GAP: Dp = Space.md

    /** Margin and the add button. */
    fun stackHeight(): Dp = Space.lg + ADD

    /** Bottom padding of the summary and records lists: the last amount scrolls clear of the button. */
    val CLEARANCE: Dp = stackHeight() + GAP
}
