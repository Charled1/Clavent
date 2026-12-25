package dev.clavent.tools.screen

import dev.clavent.decision.ScreenVerdict

/** The decision model seam for screen reads (G2/A1): :app's DecisionHub implements this. */
interface ScreenDecider {
    /** The user's request of the running turn (set by the chat / task runner). */
    var request: String?

    suspend fun screen(
        pkg: String?,
        nodes: List<UiNode>,
        goal: String?,
        afterAction: Boolean,
    ): ScreenVerdict?

    suspend fun describedTarget(
        pkg: String?,
        nodes: List<UiNode>,
        description: String,
    ): Int?
}
