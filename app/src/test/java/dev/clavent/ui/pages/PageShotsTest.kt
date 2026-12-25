package dev.clavent.ui.pages

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.ClaventApp
import dev.clavent.budget.ui.BudgetScreen
import dev.clavent.health.ui.HealthScreen
import dev.clavent.settings.AppSettings
import dev.clavent.sports.ui.SportsScreen
import dev.clavent.ui.AutomationScreen
import dev.clavent.ui.ChatScreen
import dev.clavent.ui.ChecklistScreen
import dev.clavent.ui.DiagnosticsScreen
import dev.clavent.ui.DraftsScreen
import dev.clavent.ui.MemoryScreen
import dev.clavent.ui.ProactiveScreen
import dev.clavent.ui.SettingsScreen
import dev.clavent.ui.TraceScreen
import dev.clavent.ui.futures.FuturesScreen
import dev.clavent.ui.futures.StrategiesPanel
import dev.clavent.ui.futures.rememberStrategyBoard
import dev.clavent.ui.home.AppsScreen
import dev.clavent.ui.home.HomeScreen
import dev.clavent.ui.home.rememberHome
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.setup.SetupScreen
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens every settings page and every destination as a whole screen with sample data, so a page that cannot be drawn
 * fails here and not on the phone. With -Proborazzi.test.record=true it also writes build/page-shots/<page>-<theme>.png
 * in both themes, which is how the whole app is looked over at once; nothing of it is kept in the repository.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = PageShotApplication::class, qualifiers = "tr-w390dp-h2400dp")
class PageShotsTest {
    private val recording = System.getProperty("roborazzi.test.record").toBoolean()

    private fun shoot(
        name: String,
        theme: AppSettings.Theme,
        content: @Composable (ClaventApp) -> Unit,
    ) {
        val app = RuntimeEnvironment.getApplication() as ClaventApp
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent {
            ClaventTheme(theme) {
                Surface(Modifier.fillMaxSize().page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { content(app) }
            }
        }
        repeat(12) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(60)
        }
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        if (recording) save(controller.get(), File("build/page-shots/$name-${theme.name.lowercase()}.png"))
        controller.pause().stop().destroy()
    }

    /** Drawn by hand: Roborazzi looks a view up through Espresso, which does not find a second window. */
    private fun save(
        activity: ComponentActivity,
        file: File,
    ) {
        val view = topWindow(activity)
        val shot = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(shot))
        shot.captureRoboImage(file)
    }

    /** A bottom sheet or dialog lives in its own window above the activity's; the shot is of what the user sees on top. */
    private fun topWindow(activity: ComponentActivity): View {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<*>
        return views.filterIsInstance<View>().lastOrNull { it.context.hostActivity() === activity } ?: activity.window.decorView
    }

    private fun Context.hostActivity(): Context? = generateSequence(this) { (it as? ContextWrapper)?.baseContext }.firstOrNull { it is ComponentActivity }

    private fun pages(vararg list: Pair<String, @Composable (ClaventApp) -> Unit>) {
        val themes = if (recording) listOf(AppSettings.Theme.DARK, AppSettings.Theme.LIGHT) else listOf(AppSettings.Theme.DARK)
        val failed =
            list.flatMap { (name, content) ->
                themes.mapNotNull { theme ->
                    runCatching { shoot(name, theme, content) }.exceptionOrNull()
                        ?.let { "PAGE-FAIL $name $theme: ${it.stackTraceToString().lineSequence().take(12).joinToString("\n")}" }
                }
            }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
    }

    @Test fun settings() =
        pages(
            *SettingsPage.entries
                .map { page ->
                    val content: @Composable (ClaventApp) -> Unit = { app ->
                        SettingsScreen(app, onNavigate = {}, nav = SettingsNav().apply { open(page) })
                    }
                    "settings-${page.name.lowercase()}" to content
                }.toTypedArray(),
        )

    @Test fun destinations() {
        PageSamples.fill(RuntimeEnvironment.getApplication() as ClaventApp)
        pages(
            "chat" to { ChatScreen(it, onNavigate = {}) },
            "home" to { app -> Column(Modifier.verticalScroll(rememberScrollState())) { rememberHome(app)?.let { HomeScreen(app, it, "Deniz", {}, {}, {}) {} } } },
            "apps" to { AppsScreen(it, onBack = {}, onNavigate = {}, onNewMiniApp = {}, onAsk = {}) },
            "tasks" to { AutomationScreen(it, onBack = {}) },
            "memory" to { MemoryScreen(it) },
            "lists" to { ChecklistScreen(it, onBack = {}) },
            "proactive" to { ProactiveScreen(it, onNavigate = {}, onOpenSettings = {}) },
            "proactive-settings" to { SettingsScreen(it, onNavigate = {}, nav = SettingsNav().apply { open(SettingsPage.PROACTIVE) }) },
            "drafts" to { DraftsScreen(it, onNavigate = {}, onOpenSettings = {}) },
            "budget-summary" to { BudgetScreen(it, 0) },
            "budget-records" to { BudgetScreen(it, 1) },
            "budget-invest" to { BudgetScreen(it, 2) },
            "health" to { HealthScreen(it, onBack = {}, onOpenSettings = {}, onAsk = {}) },
            "sports" to { SportsScreen(it, onBack = {}, onOpenSettings = {}, onAsk = {}) },
            "futures" to { FuturesScreen(it, onBack = {}) },
            "futures-strategies" to { app -> rememberStrategyBoard(app)?.let { StrategiesPanel(app, it, null, {}, {}) } },
            "futures-strategy" to { FuturesScreen(it, onBack = {}, initialStrategyId = "S4") },
            "traces" to { TraceScreen(it, onClose = {}) },
            "diagnostics" to { DiagnosticsScreen() },
            "setup" to { SetupScreen(it, onExit = {}) },
        )
    }
}
