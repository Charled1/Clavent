package dev.clavent.unlock

import android.view.accessibility.AccessibilityNodeInfo
import dev.clavent.tools.screen.UiNode

/** The accessibility surface the unlock device needs (G2/A1 seam): the app adapts its a11y service to this. */
interface UnlockAccessibility {
    fun keyguardNodes(): List<Pair<UiNode, AccessibilityNodeInfo>>

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
        displayId: Int,
    ): Boolean

    suspend fun tap(
        x: Float,
        y: Float,
        long: Boolean,
        displayId: Int,
    ): Boolean
}
