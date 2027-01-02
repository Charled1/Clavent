package dev.clavent.acceptance

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.clavent.ClaventApp
import dev.clavent.LaunchIntent
import dev.clavent.LaunchNav
import dev.clavent.MainActivity
import dev.clavent.OnScreen
import dev.clavent.R
import dev.clavent.brain.Motion
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import dev.clavent.budget.PlanRow
import dev.clavent.chat.handleAgent
import dev.clavent.crew.CREW_WORDS
import dev.clavent.engine.CrewStore
import dev.clavent.futures.BinanceFutures
import dev.clavent.futures.Candle
import dev.clavent.futures.ChartInput
import dev.clavent.futures.Timeframe
import dev.clavent.futures.UrlConnectionHttp
import dev.clavent.settings.AppSettings
import dev.clavent.settings.SettingBook
import dev.clavent.tools.apps.OpenScreens
import dev.clavent.ui.CrewScreen
import dev.clavent.ui.chat.WorkCloud
import dev.clavent.ui.chat.WorkShape
import dev.clavent.ui.futures.CandleChart
import dev.clavent.ui.home.BudgetDraftCard
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.welcome.HelloView
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth
import java.util.Collections

/** The pages of #50 on a real screen, in the isolated test variant with made-up records: a plan applied by a tap, and how long a frame takes. */
@RunWith(AndroidJUnit4::class)
class ScreenAcceptanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val root = File(context.filesDir, "acceptance").apply { mkdirs() }

    /** The daily app beside this one keeps its accessibility service. */
    private val ui = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    @Test fun fixture() {
        check(context.packageName.endsWith(".forge"))
        when (InstrumentationRegistry.getArguments().getString("phase")) {
            "plan" -> plan()
            "frames" -> frames()
            "crew" -> crew()
            "live" -> live()
            "links" -> links()
            else -> error("name a phase")
        }
    }

    private fun show(
        scenario: ActivityScenario<MainActivity>,
        content: @Composable () -> Unit,
    ) = scenario.onActivity { it.fill(content) }

    private fun MainActivity.fill(content: @Composable () -> Unit) =
        setContent { ClaventTheme(AppSettings.Theme.DARK) { Column(Modifier.fillMaxSize().background(Cp.colors.bgBase).safeDrawingPadding()) { content() } } }

    private fun find(text: String): AccessibilityNodeInfo {
        fun AccessibilityNodeInfo.search(): AccessibilityNodeInfo? = if (this.text?.toString() == text) this else (0 until childCount).firstNotNullOfOrNull { getChild(it)?.search() }
        repeat(50) {
            ui.rootInActiveWindow?.takeIf { it.packageName == context.packageName }?.search()?.let { return it }
            Thread.sleep(100)
        }
        error("not on the screen: $text")
    }

    private fun tap(text: String) {
        var node: AccessibilityNodeInfo? = find(text)
        while (node != null && !node.isClickable) node = node.parent
        assertTrue("$text takes no tap", node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun photo(name: String) = File(root, name).outputStream().use { ui.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** Every allowed link opens its own screen in the running app, and none of them is the old menu. */
    private fun links() {
        val wrong = mutableListOf<String>()
        // Not closed: a scenario loses its activity once a link gives that activity a new intent.
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        for (id in OpenScreens.ids) {
            val link = LaunchNav.openScreenLink(id)!!
            val want = LaunchNav.resolve(LaunchIntent(link, null, Intent.ACTION_VIEW, true, 0, null))
            OnScreen.place = null
            val open = Intent(Intent.ACTION_VIEW, Uri.parse(link), context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            Handler(Looper.getMainLooper()).post { context.startActivity(open) }
            val until = SystemClock.uptimeMillis() + 4_000
            while (!OnScreen.shows(want) && SystemClock.uptimeMillis() < until) Thread.sleep(50)
            Thread.sleep(250)
            if (!OnScreen.shows(want) || OnScreen.place?.destination == Destination.MENU) wrong += "$id -> ${OnScreen.place}"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun plan() {
        val app = context.applicationContext as ClaventApp
        val now = YearMonth.now()
        for (back in 1L..2L) {
            val ym = now.minusMonths(back)
            app.budgetStore.update(ym) {
                it.copy(
                    plan = listOf(PlanRow("Deneme market", Kind.VARIABLE, 0)),
                    entries =
                        listOf(
                            Entry(ym.atDay(1), Money.lira(40_000 + back * 5_000), Kind.INCOME, "Deneme gelir", "", ""),
                            Entry(ym.atDay(3), Money.lira(6_000), Kind.VARIABLE, "Deneme market", "", ""),
                        ),
                )
            }
        }
        val limit = { app.budgetStore.limits()["Deneme market"] }
        app.budgetStore.setLimit("Deneme market", null)
        val records = { (1L..2L).map { app.budgetStore.read(now.minusMonths(it)).entries } }
        val before = records()
        val draft = app.budgetDrafts.make(mapOf("Deneme market" to Money.lira(5_000)), null, "Deneme planı")
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            show(scenario) { BudgetDraftCard(app, draft.id) {} }
            tap(context.getString(R.string.draft_show))
            find(context.getString(R.string.draft_only))
            photo("plan.png")
            assertEquals("nothing before the tap", null, limit())
            tap(context.getString(R.string.draft_apply))
            find(context.getString(R.string.draft_applied))
            assertEquals(Money.lira(5_000), limit())
            tap(context.getString(R.string.draft_undo))
            find(context.getString(R.string.draft_undone))
            assertEquals(null, limit())
        }
        assertEquals(before, records())
    }

    /** An agent changes its own setting; the user reads why on its card, locks it with a tap, and the lock holds. */
    private fun crew() {
        val app = context.applicationContext as ClaventApp
        val book = app.areaDesk.book
        val owner = "arsivci"
        val key = "auto_archive"
        val crew = CrewStore(context.filesDir)
        check(!book.locked(key)) { "left over from an earlier run" }
        val old = app.settings.autoArchive.value
        val why = "Deneme gerekçesi"
        assertEquals(SettingBook.Outcome.Done::class, book.set(key, (!old).toString(), why, asked = true)::class)
        assertEquals(!old, app.settings.autoArchive.value)
        assertTrue(runBlocking { context.handleAgent("/agent $owner neden") { true } }.contains(why))
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            show(scenario) { CrewScreen(app, {}, {}, {}, {}, {}, {}, {}, {}) }
            val name = context.getString(CREW_WORDS.getValue(owner).name)
            scrollTo(name)
            photo("crew.png")
            tap(name)
            find(context.getString(R.string.crew_talk))
            Thread.sleep(600)
            photo("crew-card.png")
            tap(context.getString(R.string.agent_lock))
            find(context.getString(R.string.agent_unlock))
            assertTrue(book.locked(key))
            assertEquals("a lock holds against the agent", SettingBook.Outcome.Refused::class, book.set(key, old.toString(), "yine", asked = true)::class)
            tap(context.getString(R.string.agent_unlock))
            find(context.getString(R.string.agent_lock))
            assertTrue(!book.locked(key))
            tap(context.getString(R.string.agent_restore))
            repeat(50) { if (app.settings.autoArchive.value != old) Thread.sleep(100) }
            assertEquals("the old value is back", old, app.settings.autoArchive.value)
        }
        assertTrue(owner !in crew.state().locked)
    }

    private fun scrollTo(text: String) {
        fun AccessibilityNodeInfo.first(ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? = if (ok(this)) this else (0 until childCount).firstNotNullOfOrNull { getChild(it)?.first(ok) }
        repeat(25) {
            val page = ui.rootInActiveWindow?.takeIf { it.packageName == context.packageName }
            if (page?.first { it.text?.toString() == text } != null) return
            page?.first { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            Thread.sleep(300)
        }
        error("never came into view: $text")
    }

    /** What the exchange publishes to everyone; no account, no key and no order. */
    private fun live() {
        val bars = BinanceFutures(UrlConnectionHttp(), { "https://fapi.binance.com" }, { null }).klines("BTCUSDT", Timeframe.H1, 500)
        assertEquals(500, bars.size)
        assertTrue(System.currentTimeMillis() - bars.last().openTime < 2 * 3_600_000L)
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            show(scenario) { CandleChart(ChartInput(bars, emptyList(), emptyList()), Timeframe.H1, Modifier.fillMaxSize()) }
            Thread.sleep(1_200)
            photo("live.png")
        }
    }

    private fun frames() {
        assertTrue(Motion.nativeReady)
        var price = 68_000.0
        val bars =
            List(1_500) { i ->
                val open = price
                price *= 1 + ((i * 7919) % 101 - 49) / 12_000.0
                Candle(1_790_000_000_000L + i * 3_600_000L, open, maxOf(open, price) * 1.002, minOf(open, price) * 0.998, price, 1.0)
            }
        val scenes =
            listOf<Pair<String, @Composable () -> Unit>>(
                "clouds" to { WorkShape.entries.forEach { WorkCloud(it, size = 96.dp) } },
                "waking" to {
                    var ms by remember { mutableLongStateOf(0L) }
                    LaunchedEffect(Unit) {
                        val first = withFrameMillis { it }
                        while (true) ms = withFrameMillis { it } - first
                    }
                    HelloView(ms, { (ms % 6_000) / 6_000f }, {}, {}, {})
                },
                "live-chart" to {
                    // The price moves in every frame: far more often than an exchange sends it.
                    var turn by remember { mutableIntStateOf(0) }
                    LaunchedEffect(Unit) { while (true) withFrameMillis { turn++ } }
                    val last = bars.last()
                    val close = last.close * (1 + (turn % 40 - 20) / 20_000.0)
                    val live = bars.dropLast(1) + last.copy(close = close, high = maxOf(last.high, close), low = minOf(last.low, close))
                    CandleChart(ChartInput(live, emptyList(), emptyList()), Timeframe.H1, Modifier.fillMaxSize())
                },
            )
        val thread = HandlerThread("frames").apply { start() }
        val report = StringBuilder()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            lateinit var page: MainActivity
            scenario.onActivity { page = it }
            // A scene that never rests would keep ActivityScenario waiting for an idle screen.
            val main = Handler(page.mainLooper)
            for ((name, scene) in scenes) {
                main.post { page.fill(scene) }
                Thread.sleep(WARM_MS)
                val seen = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
                val listener =
                    Window.OnFrameMetricsAvailableListener {
                            _,
                            m,
                            _,
                        ->
                        seen += m.getMetric(FrameMetrics.TOTAL_DURATION) to if (android.os.Build.VERSION.SDK_INT >= 31) m.getMetric(FrameMetrics.DEADLINE) else 16_666_667L
                    }
                main.post { page.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
                Thread.sleep(MEASURE_MS)
                main.post { page.window.removeOnFrameMetricsAvailableListener(listener) }
                photo("frames-$name.png")
                val all = seen.toList()
                assertTrue("$name drew only ${all.size} frames", all.size > 60)
                val times = all.map { it.first / 1e6 }.sorted()
                val late = all.count { (took, deadline) -> took > deadline }
                report.appendLine("%s: %d frames, p50 %.1f ms, p95 %.1f ms, late %d".format(java.util.Locale.ROOT, name, times.size, times[times.size / 2], times[times.size * 95 / 100], late))
            }
            main.post { page.fill {} }
        }
        thread.quitSafely()
        File(root, "frames.txt").writeText(report.toString())
        instrumentation.sendStatus(0, android.os.Bundle().apply { putString("frames", "\n$report") })
    }

    private companion object {
        const val WARM_MS = 1_500L
        const val MEASURE_MS = 6_000L
    }
}
