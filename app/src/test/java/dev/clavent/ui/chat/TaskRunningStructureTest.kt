package dev.clavent.ui.chat

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.GrantSpan
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ApprovalSheet
import dev.clavent.ui.NextTime
import dev.clavent.ui.NextTimeSentence
import dev.clavent.ui.FreshRecomposerHost
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Stitch 22 (task running): the header stop pill, the steps card and the thin progress line,
 * plus the shared approval card (Stitch 01, batch3) resolving a real pending ask. createComposeRule
 * cannot launch ComponentActivity under Robolectric here (no manifest entry), so the tests host a
 * Robolectric activity and drive its semantics tree directly; the visual lock is
 * TaskRunningScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class TaskRunningStructureTest {
    private fun idleMain() {
        // Pump the paused main looper and advance its clock a few frames, so a state change
        // from a click gets its recomposition before the semantics tree is read again.
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        looper.idle()
        host?.frame()
        looper.idleFor(java.time.Duration.ofMillis(32))
        looper.idle()
    }

    private var controller: org.robolectric.android.controller.ActivityController<*>? = null
    private var host: FreshRecomposerHost? = null

    @After fun tearDown() {
        // Dispose each composition, or its recomposer keeps consuming choreographer frames
        // and later tests in this class never recompose a click's state change.
        host?.dispose()
        host = null
        controller?.destroy()
        controller = null
        idleMain()
    }

    /** Window roots that existed before this test rendered: leftovers of other test classes. */
    private var foreignRoots: Set<View> = emptySet()

    private fun windowRoots(): List<View> {
        val globalClass = Class.forName("android.view.WindowManagerGlobal")
        val instance = globalClass.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        val roots = globalClass.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<*>
        return roots.filterIsInstance<View>()
    }

    private fun render(content: @Composable () -> Unit): ComponentActivity {
        foreignRoots = windowRoots().toSet()
        val built = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = built
        val activity = built.get()
        host = FreshRecomposerHost(activity) { ClaventTheme(AppSettings.Theme.DARK) { content() } }
        idleMain()
        return activity
    }

    private fun findComposeViews(
        root: View,
        into: MutableList<View>,
    ) {
        if (root.javaClass.simpleName == "AndroidComposeView") into += root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) findComposeViews(root.getChildAt(i), into)
        }
    }

    private fun ownersOf(activity: ComponentActivity): List<SemanticsOwner> {
        idleMain()
        // The dropdown lives in its own popup window, outside the activity decor: search every
        // window the window manager holds, this activity's decor first. Roots that were already
        // there before render() belong to other test classes (same composables, stale state) and
        // are skipped, or firstOrNull() and clicks land on a leftover tree in the broad suite.
        val decor = activity.window.decorView
        val roots = windowRoots().filter { it !== decor && it !in foreignRoots }
        val views = mutableListOf<View>()
        (listOf(decor) + roots).forEach { findComposeViews(it, views) }
        return views.mapNotNull { view ->
            val getter = view.javaClass.getMethod("getSemanticsOwner")
            getter.isAccessible = true
            getter.invoke(view) as? SemanticsOwner
        }
    }

    private fun findByTag(
        node: SemanticsNode,
        tag: String,
    ): SemanticsNode? =
        if (node.config.getOrElse(SemanticsProperties.TestTag) { "" } == tag) {
            node
        } else {
            node.children.firstNotNullOfOrNull { findByTag(it, tag) }
        }

    /** A merged-tree node carrying [text] and a click — a button as accessibility sees it. */
    private fun findClickableByText(
        node: SemanticsNode,
        text: String,
    ): SemanticsNode? {
        val texts = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
        if (text in texts.map { it.text } && node.config.getOrNull(SemanticsActions.OnClick) != null) return node
        return node.children.firstNotNullOfOrNull { findClickableByText(it, text) }
    }

    private fun textsOf(
        node: SemanticsNode,
        into: MutableList<String>,
    ) {
        node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.forEach { into += it.text }
        node.children.forEach { textsOf(it, into) }
    }

    private fun clickNode(node: SemanticsNode) {
        node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
        idleMain()
    }

    private fun clickTag(
        activity: ComponentActivity,
        tag: String,
    ) {
        repeat(20) {
            val node = ownersOf(activity).firstOrNull()?.let { findByTag(it.unmergedRootSemanticsNode, tag) }
            if (node != null && node.config.getOrNull(SemanticsActions.OnClick) != null) {
                clickNode(node)
                return
            }
        }
        val texts = mutableListOf<String>()
        ownersOf(activity).firstOrNull()?.let { textsOf(it.unmergedRootSemanticsNode, texts) }
        fail("no clickable node with tag $tag; texts=$texts")
    }

    private fun clickText(
        activity: ComponentActivity,
        text: String,
    ) {
        repeat(20) {
            ownersOf(activity).forEach { owner ->
                findClickableByText(owner.rootSemanticsNode, text)?.let { node ->
                    clickNode(node)
                    return
                }
            }
        }
        val texts = mutableListOf<String>()
        ownersOf(activity).forEach { textsOf(it.rootSemanticsNode, texts) }
        fail("no clickable node with text $text; texts=$texts")
    }

    private fun assertTagShown(
        activity: ComponentActivity,
        tag: String,
    ) {
        repeat(20) {
            if (ownersOf(activity).firstOrNull()?.let { findByTag(it.unmergedRootSemanticsNode, tag) } != null) return
        }
        fail("no node with tag $tag")
    }

    private fun assertTextShown(
        activity: ComponentActivity,
        text: String,
    ) {
        var texts = mutableListOf<String>()
        repeat(20) {
            texts = mutableListOf()
            ownersOf(activity).firstOrNull()?.let { textsOf(it.unmergedRootSemanticsNode, texts) }
            if (text in texts) return
        }
        fail("no node with text $text; texts=$texts")
    }

    private fun approvalCenter(): ApprovalCenter =
        ApprovalCenter(
            RuntimeEnvironment.getApplication(),
            iconRes = android.R.drawable.ic_dialog_info,
            channelNameRes = R.string.app_name,
            allowRes = R.string.approve_allow,
            denyRes = R.string.approve_deny,
        )

    /** Asks for real, so the pending card sits in the center exactly as in the app. */
    private fun askPending(
        approvals: ApprovalCenter,
        title: String,
        detail: String,
    ): CompletableDeferred<ApprovalAnswer> {
        val answer = CompletableDeferred<ApprovalAnswer>()
        CoroutineScope(Dispatchers.Main).launch { answer.complete(approvals.ask("phone_send_message", title, detail)) }
        repeat(50) {
            idleMain()
            if (approvals.pending.value.isNotEmpty()) return answer
        }
        error("the ask never became pending")
    }

    @Test fun stopPill_callsOnStop() {
        var stopped = false
        val activity = render { TaskRunningStopPill { stopped = true } }
        clickTag(activity, "task-running-stop")
        assertTrue(stopped)
    }

    @Test fun personalAgentBar_stopsWhileWorkingAndOnlyThen() {
        assertEquals(AgentStop.NONE, agentStop(busy = false, jobs = 0, tasks = 0))
        assertEquals(AgentStop.NOW, agentStop(busy = true, jobs = 0, tasks = 0))
        assertEquals(AgentStop.NOW, agentStop(busy = false, jobs = 1, tasks = 0))
        assertEquals(AgentStop.ASK, agentStop(busy = true, jobs = 1, tasks = 1))
        var stopped = false
        val activity = render { ThreadBar(2, false, {}, {}, onStop = { stopped = true }) {} }
        clickTag(activity, "task-running-stop")
        assertTrue(stopped)
    }

    @Test fun personalAgentBar_idleHasNoStop() {
        val activity = render { ThreadBar(0, false, {}, {}) {} }
        assertTrue(ownersOf(activity).none { findByTag(it.unmergedRootSemanticsNode, "task-running-stop") != null })
    }

    @Test fun approvalSheet_allow_resolvesThePendingCard() {
        val approvals = approvalCenter()
        val answer = askPending(approvals, "Anne'ye SMS gönderilsin mi?", "Akşam eve erken geleceğim.")
        val activity = render { ApprovalSheet(approvals.pending.value.first(), approvals) }
        clickText(activity, activity.getString(dev.clavent.R.string.ask_yes_send))
        assertEquals(ApprovalAnswer.ALLOWED, runBlocking { answer.await() })
    }

    @Test fun approvalSheet_deny_resolvesThePendingCard() {
        val approvals = approvalCenter()
        val answer = askPending(approvals, "Anne'ye SMS gönderilsin mi?", "Akşam eve erken geleceğim.")
        val activity = render { ApprovalSheet(approvals.pending.value.first(), approvals) }
        clickText(activity, activity.getString(dev.clavent.R.string.ask_no_send))
        assertEquals(ApprovalAnswer.refused(dev.clavent.policy.Refusal.USER_DENIED), runBlocking { answer.await() })
    }

    @Test fun nextTime_theWordOpensTheChoicesAndTakesOne() {
        var picked: NextTime? = null
        val activity = render { NextTimeSentence(listOf(NextTime(), NextTime(GrantSpan.TASK), NextTime(quiet = true)), NextTime()) { picked = it } }
        clickTag(activity, "approval-next")
        clickText(activity, activity.getString(R.string.ask_next_task).replaceFirstChar { it.uppercase() })
        assertEquals(NextTime(GrantSpan.TASK), picked)
    }

    @Test fun stepsCard_liveHeaderToolChipsAndDetailExpander() {
        val approvals = approvalCenter()
        val tools =
            listOf(
                ChatItem.Tool("t1", "bildirim_ara", "Bildirimlerde fatura aradı", result = "6 bildirim"),
                ChatItem.Tool("t2", "eposta_oku", "E-postada faturaları okudu", result = "2 fatura"),
                ChatItem.Tool("t3", "fatura_karsilastir", "Ödenmemişleri karşılaştırıyor"),
            )
        val activity =
            render {
                JobStepsCard(
                    tools = tools,
                    running = true,
                    approvals = approvals,
                    showApproval = true,
                    since = System.currentTimeMillis() - 34_000L,
                )
            }
        assertTagShown(activity, "task-steps-title")
        assertTagShown(activity, "task-steps-count")
        val shown = mutableListOf<String>()
        ownersOf(activity).forEach { textsOf(it.unmergedRootSemanticsNode, shown) }
        assertTrue("no tool names before the details are asked for", "bildirim_ara" !in shown)
        clickTag(activity, "task-steps-details")
        assertTextShown(activity, "bildirim_ara")
        clickTag(activity, "task-step-details-t1")
        assertTextShown(activity, "6 bildirim")
    }

    @Test fun wiring_headerStopComposerHintAndApprovalResolve() {
        val chat = java.io.File("src/main/java/dev/clavent/ui/ChatScreen.kt").readText()
        assertTrue(chat.contains("TaskRunningHeaderStop(app)"))
        assertTrue(chat.contains("R.string.chat_task_running"))
        assertTrue(java.io.File("src/main/java/dev/clavent/ui/chat/ComposerField.kt").readText().contains("R.string.chat_hint_running"))
        val sheet = java.io.File("src/main/java/dev/clavent/ui/ApprovalSheet.kt").readText()
        assertTrue(sheet.contains("approvals.resolve(p.id, true, verified = true)"))
        assertTrue(sheet.contains("approvals.resolve(p.id, false)"))
        assertTrue(sheet.contains("approvals.resolve(p.id, true, it.quiet, grantSpan = it.span)"))
    }
}
