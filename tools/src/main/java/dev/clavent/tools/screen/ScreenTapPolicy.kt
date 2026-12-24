package dev.clavent.tools.screen

import dev.clavent.mcp.ToolContext
import dev.clavent.policy.Hardline
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.withContext

/**
 * Fail-safe classification for taps, including canvas UI that has no accessibility node.
 * What is classified is what the tap actually clicks: for a node/text tap that is the clickable
 * ancestor (ScreenTools walks the parent chain into [ancestors]), so a child icon inside a send
 * button is outward even though the child itself carries no send label.
 */
object ScreenTapPolicy {
    fun needsApproval(
        ui: UiNode?,
        containing: List<UiNode>,
        visualLabel: String?,
        coordinateTap: Boolean,
        ancestors: List<UiNode> = emptyList(),
    ): Boolean =
        // A point with no accessibility node is unclassified; canvas controls can change under the model,
        // so a coordinate tap there asks before the first side effect.
        outwardNode(ui, containing, ancestors) != null ||
            (visualLabel != null && Hardline.isOutward(visualLabel, null)) ||
            (coordinateTap && ui == null)

    /** The first classified node that is outward (target, clickable ancestors, then everything under the point). */
    fun outwardNode(
        ui: UiNode?,
        containing: List<UiNode>,
        ancestors: List<UiNode> = emptyList(),
    ): UiNode? = (listOfNotNull(ui) + ancestors + containing).firstOrNull(::isOutwardNode)

    /** Text, description and hint are all checked: a node's text can hide a "Gönder" description. */
    private fun isOutwardNode(node: UiNode): Boolean =
        listOfNotNull(node.text, node.desc, node.hint).any { Hardline.isOutward(it, node.viewId) } ||
            Hardline.isOutward(null, node.viewId)
}

/**
 * The approval an outward tap / submit asks through the normal path, marked TaskCalls.Outward:
 * ask mode shows the card, auto mode must not approve it, full approval and the quiet window still can.
 * (An explicit stored per-app ASK rule is AlwaysAsk instead — PolicyEngine's app-access branch.)
 */
object OutwardApproval {
    suspend fun ask(
        ctx: ToolContext,
        title: String,
        detail: String,
    ): Boolean = withContext(TaskCalls.Outward()) { ctx.requestApproval(title, detail) }

    /** screen_type asks only when it submits outside a search field; plain typing never asks. */
    fun typeNeedsAsk(
        submit: Boolean,
        searchField: Boolean,
    ): Boolean = submit && !searchField
}
