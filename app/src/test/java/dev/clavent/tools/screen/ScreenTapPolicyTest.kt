package dev.clavent.tools.screen

import dev.clavent.policy.Hardline
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTapPolicyTest {
    private fun node(
        label: String?,
        viewId: String? = null,
    ) = UiNode("android.widget.Button", label, null, null, viewId, 0, 0, 100, 100, clickable = true)

    private fun needsWith(
        ui: UiNode,
        ancestors: List<UiNode>,
    ): Boolean =
        ScreenTapPolicy.needsApproval(
            ui,
            emptyList(),
            null,
            coordinateTap = false,
            ancestors = ancestors,
        )

    @Test fun canvasSendFoundByOcrRequiresApproval() {
        assertTrue(ScreenTapPolicy.needsApproval(null, emptyList(), "Gönder", coordinateTap = true))
        assertTrue(ScreenTapPolicy.needsApproval(null, emptyList(), "Öde", coordinateTap = true))
    }

    @Test fun unclassifiedCanvasTapRequiresApprovalEvenWithoutOcr() {
        assertTrue(ScreenTapPolicy.needsApproval(null, emptyList(), null, coordinateTap = true))
        assertTrue(ScreenTapPolicy.needsApproval(null, emptyList(), "Harmless canvas label", coordinateTap = true))
    }

    @Test fun classifiedTreeNodeKeepsExistingBehavior() {
        assertFalse(ScreenTapPolicy.needsApproval(node("Devam"), emptyList(), null, coordinateTap = true))
        assertTrue(ScreenTapPolicy.needsApproval(node(null, "com.x:id/send"), emptyList(), null, coordinateTap = true))
        assertFalse(ScreenTapPolicy.needsApproval(node("Devam"), emptyList(), null, coordinateTap = false))
    }

    @Test fun childInsideSendAncestorRequiresApprovalForNodeTap() {
        val child = node("arrow")
        val ancestorById = node(null, "com.whatsapp:id/send")
        val ancestorByDesc =
            UiNode(
                "android.widget.ImageButton", null, "Gönder", null,
                "com.whatsapp:id/send_button", 0, 0, 100, 100, clickable = true,
            )
        // A node/text tap clicks the clickable ancestor (ScreenTools), so its chain is classified too.
        assertTrue(needsWith(child, listOf(ancestorById)))
        assertTrue(needsWith(child, listOf(ancestorByDesc)))
    }

    @Test fun descAloneMakesNodeOutwardEvenWhenTextDiffers() {
        val n = UiNode("android.widget.ImageButton", "ok", "Gönder", null, null, 0, 0, 100, 100, clickable = true)
        assertTrue(ScreenTapPolicy.needsApproval(n, emptyList(), null, coordinateTap = false))
    }

    @Test fun plainNonOutwardTapStillDoesNotAsk() {
        assertFalse(
            ScreenTapPolicy.needsApproval(
                node("Devam"),
                listOf(node("Mesaj")),
                null,
                coordinateTap = false,
                ancestors = listOf(node(null, "com.x:id/continue_button")),
            ),
        )
    }

    @Test fun everyTreeNodeUnderThePointIsChecked() {
        val nodes = listOf(node("Mesaj"), node(null, "com.x:id/send_btn"))
        assertTrue(ScreenTapPolicy.needsApproval(null, nodes, null, coordinateTap = true))
        assertTrue(Hardline.isOutward(null, "com.x:id/send_btn"))
    }
}
