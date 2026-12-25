package dev.clavent.ui.settings

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.clavent.settings.AppSettings
import dev.clavent.ui.FreshRecomposerHost
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/**
 * PC connect rows under Robolectric: the copy buttons exist, the token is read and copied only after
 * the (faked) device-credential gate succeeds, and the `adb forward` copy needs neither gate nor token.
 * Hosted on a Robolectric activity like TaskRunningStructureTest, whose helpers this mirrors.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = ScreenshotTestApplication::class,
    qualifiers = "w390dp-h844dp",
)
class PcConnectRowsTest {
    private var controller: org.robolectric.android.controller.ActivityController<*>? = null
    private var host: FreshRecomposerHost? = null

    private fun idleMain() {
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idle()
        host?.frame()
        looper.idleFor(Duration.ofMillis(32))
        looper.idle()
    }

    private fun pumpMain() {
        repeat(20) { idleMain() }
    }

    @After fun tearDown() {
        host?.dispose()
        host = null
        controller?.destroy()
        controller = null
        idleMain()
    }

    private fun render(content: @Composable () -> Unit): ComponentActivity {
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
        val globalClass = Class.forName("android.view.WindowManagerGlobal")
        val instance = globalClass.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        val roots = globalClass.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
        val views = mutableListOf<View>()
        (roots + activity.window.decorView).forEach { findComposeViews(it, views) }
        return views.mapNotNull { view ->
            val getter = view.javaClass.getMethod("getSemanticsOwner")
            getter.isAccessible = true
            getter.invoke(view) as? SemanticsOwner
        }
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

    private fun allTexts(activity: ComponentActivity): List<String> {
        val texts = mutableListOf<String>()

        fun collect(node: SemanticsNode) {
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.forEach { texts += it.text }
            node.children.forEach { collect(it) }
        }
        ownersOf(activity).forEach { collect(it.rootSemanticsNode) }
        return texts
    }

    private fun clickText(
        activity: ComponentActivity,
        text: String,
    ) {
        repeat(20) {
            val clicked =
                ownersOf(activity).firstNotNullOfOrNull { owner ->
                    findClickableByText(owner.rootSemanticsNode, text)?.let { node ->
                        node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                        true
                    }
                }
            if (clicked == true) {
                idleMain()
                return
            }
        }
        failNoNode(activity, text)
    }

    private fun failNoNode(
        activity: ComponentActivity,
        text: String,
    ): Nothing = throw AssertionError("no clickable node with text $text; texts=${allTexts(activity)}")

    private fun assertTextShown(
        activity: ComponentActivity,
        text: String,
    ) {
        repeat(20) {
            if (text in allTexts(activity)) return
        }
        throw AssertionError("text not shown: $text; texts=${allTexts(activity)}")
    }

    @Test fun copyButtonsExistAndTokenIsNotReadBeforeTheGate() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = 51234,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = { false },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        assertTextShown(activity, "Copy the access key")
        assertTextShown(activity, "Copy Claude Code command")
        assertTextShown(activity, "Copy OpenCode config")
        assertTextShown(activity, "Copy adb forward command")
        assertTextShown(activity, "Copy PC setup")
        assertTextShown(activity, "On your computer, run: adb forward tcp:51234 tcp:51234")
        assertEquals(0, tokenReads)
        assertTrue(clipboard.writes.isEmpty())
    }

    @Test fun tokenIsNotCopiedWhenTheGateFails() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = 51234,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = { false },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        clickText(activity, "Copy the access key")
        pumpMain()
        assertEquals(0, tokenReads)
        assertTrue(clipboard.writes.isEmpty())
        assertNull(clipboard.stored)
        assertTextShown(activity, "Authentication was not completed, so nothing was copied.")
    }

    @Test fun claudeCommandIsCopiedOnlyAfterTheGateSucceeds() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = 51234,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = { true },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        clickText(activity, "Copy Claude Code command")
        pumpMain()
        assertEquals(1, tokenReads)
        assertEquals(PcConnectSnippets.claudeCodeCommand(51234, "fake-token-for-test"), clipboard.stored)
        assertEquals(SENSITIVE_CLIPBOARD_CLEAR_MS, scheduler.entries.single().delayMs)
        assertTextShown(activity, "Copied. The clipboard clears in 60 s.")
    }

    @Test fun adbForwardCopiesWithoutGateOrToken() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var confirms = 0
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = 51234,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = {
                        confirms++
                        true
                    },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        clickText(activity, "Copy adb forward command")
        pumpMain()
        assertEquals(0, confirms)
        assertEquals(0, tokenReads)
        assertEquals("adb forward tcp:51234 tcp:51234", clipboard.stored)
        assertTextShown(activity, "Copied.")
    }

    @Test fun pcSetupCopiesWithoutGateOrToken() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var confirms = 0
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = 51234,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = {
                        confirms++
                        true
                    },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        clickText(activity, "Copy PC setup")
        pumpMain()
        assertEquals(0, confirms)
        assertEquals(0, tokenReads)
        assertEquals(PcConnectSnippets.pcSetup(51234), clipboard.stored)
        assertTextShown(activity, "Copied.")
    }

    @Test fun serverOffShowsNoCopyButtons() {
        val clipboard = FakeSensitiveClipboardPort()
        val scheduler = FakeDelayedScheduler()
        var tokenReads = 0
        val activity =
            render {
                PcConnectRows(
                    boundPort = null,
                    tokenProvider = {
                        tokenReads++
                        "fake-token-for-test"
                    },
                    confirmCopy = { true },
                    copier = SensitiveClipboardCopier(clipboard, scheduler),
                )
            }
        assertTextShown(activity, "The server is not running, so there is nothing to copy yet.")
        assertTrue("Copy the access key" !in allTexts(activity))
        assertEquals(0, tokenReads)
        assertTrue(clipboard.writes.isEmpty())
    }
}
