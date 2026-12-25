package dev.clavent.futures

import android.content.Intent
import android.content.res.Configuration
import android.os.LocaleList
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class FuturesScreenTest {
    @Test fun cardVisibleOpensBiometricPromptAndProtectsScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as ClaventApp
        val proposal = seedProposal(app)
        val intent =
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, "FUTURES")
                .putExtra(MainActivity.EXTRA_PROPOSAL, proposal.id)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val approve =
                awaitClickable(context.getString(R.string.futures_approve))
                    ?: throw AssertionError("Approve button was not rendered")
            assertTrue(ProtectedScreen.isOpen())
            assertTrue(approve.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val prompt = awaitNode(context.getString(R.string.futures_confirm_title))
            if (prompt == null) {
                val root = InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow
                throw AssertionError("Biometric prompt did not open: ${root?.let(::dump)}")
            }
            scenario.onActivity { assertTrue(ProtectedScreen.isOpen()) }
        }
    }

    @Test fun blockingRuleDeleteRequiresBiometric() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as ClaventApp
        val rule =
            LearnedRule(
                "screen-block-rule",
                "blocked setup",
                Cond.SetupIn(setOf("trend")),
                RuleMode.BLOCK,
                null,
                System.currentTimeMillis(),
                runBlocking { app.futures.client.contextId() },
            )
        runBlocking { app.futures.store.saveRule(rule) }
        val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "FUTURES")
        ActivityScenario.launch<MainActivity>(intent).use {
            val lessons =
                awaitClickable(context.getString(R.string.futures_tab_lessons))
                    ?: throw AssertionError("Lessons tab was not rendered")
            assertTrue(lessons.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val delete =
                awaitClickable(context.getString(R.string.futures_delete))
                    ?: throw AssertionError("Rule delete button was not rendered")
            assertTrue(delete.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val prompt = awaitNode(context.getString(R.string.futures_confirm_delete_block_rule))
            if (prompt == null) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                throw AssertionError("Rule deletion biometric prompt did not open: ${root?.let(::dump)}")
            }
            assertTrue(runBlocking { app.futures.store.rules().any { it.id == rule.id } })
        }
    }

    @Test fun turkishPartialPercentFormatsRenderOnce() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val locale = Locale.forLanguageTag("tr-TR")
        val configuration =
            Configuration(base.resources.configuration).apply {
                setLocale(locale)
                setLocales(LocaleList(locale))
            }
        val context = base.createConfigurationContext(configuration)
        val card = context.getString(R.string.futures_partial_action, 50.0)
        val confirmation = context.getString(R.string.futures_confirm_partial, "Testnet", "BTCUSDT", "Long", 50.0)
        assertTrue("card=$card", card.contains("%50"))
        assertTrue(confirmation.contains("%50"))
        assertFalse(card.contains("%1$"))
        assertFalse(confirmation.contains("%4$"))
        assertEquals("Pozisyonun %50 kadarını kapat", card)
    }

    @Test fun chartTabOpensOfflineWebView() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as ClaventApp
        val proposal = seedProposal(app)
        val intent =
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, "FUTURES")
                .putExtra(MainActivity.EXTRA_PROPOSAL, proposal.id)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            val chart =
                awaitClickable(context.getString(R.string.futures_tab_chart))
                    ?: throw AssertionError("Chart tab was not rendered")
            assertTrue(chart.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val webView =
                awaitClass("android.webkit.WebView")
                    ?: throw AssertionError("Offline chart WebView was not opened")
            assertTrue(webView.isVisibleToUser)
            scenario.onActivity { assertTrue(ProtectedScreen.isOpen()) }
        }
    }

    private fun seedProposal(app: ClaventApp): Proposal {
        val now = System.currentTimeMillis()
        val proposal =
            Proposal(
                id = "screen-proposal-${System.currentTimeMillis()}",
                source = Source.CHAT,
                symbol = "BTCUSDT",
                side = Side.LONG,
                entry = 100.0,
                stop = 95.0,
                tp = 110.0,
                invalidation = 94.0,
                setup = "trend",
                reasoning = "instrumented test",
                drawings = emptyList(),
                indicators = emptyMap(),
                lessonsUsed = emptyList(),
                createdAt = now,
                expiresAt = now + 15 * 60_000L,
                gate = GateResult(true, emptyList(), emptyList(), emptyList(), null),
                status = ProposalStatus.OPEN,
                contextId = runBlocking { app.futures.client.contextId() },
            )
        runBlocking { app.futures.store.saveProposal(proposal) }
        return proposal
    }

    private fun awaitClass(name: String): AccessibilityNodeInfo? {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            val root = instrumentation.uiAutomation.rootInActiveWindow
            root?.let { findClass(it, name) }?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    private fun findClass(
        node: AccessibilityNodeInfo,
        name: String,
    ): AccessibilityNodeInfo? {
        if (node.className?.toString() == name) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> findClass(child, name)?.let { return it } }
        }
        return null
    }

    private fun awaitNode(text: String): AccessibilityNodeInfo? {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            val root = instrumentation.uiAutomation.rootInActiveWindow
            root?.let { find(it, text) }?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    private fun awaitClickable(text: String): AccessibilityNodeInfo? {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < deadline) {
            instrumentation.waitForIdleSync()
            val root = instrumentation.uiAutomation.rootInActiveWindow
            root?.let { findClickable(it, text) }?.let { return it }
            Thread.sleep(100)
        }
        return null
    }

    private fun findClickable(
        node: AccessibilityNodeInfo,
        text: String,
    ): AccessibilityNodeInfo? {
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) {
            var current: AccessibilityNodeInfo? = node
            while (current != null && !current.isClickable) current = current.parent
            return current ?: node
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> findClickable(child, text)?.let { return it } }
        }
        return null
    }

    private fun dump(node: AccessibilityNodeInfo): String =
        "[${node.text ?: node.contentDescription ?: ""}]" +
            (0 until node.childCount).joinToString("") { i -> node.getChild(i)?.let(::dump).orEmpty() }

    private fun find(
        node: AccessibilityNodeInfo,
        text: String,
    ): AccessibilityNodeInfo? {
        if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> find(child, text)?.let { return it } }
        }
        return null
    }
}
