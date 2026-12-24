package dev.clavent.ui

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
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.settings.AppSettings
import dev.clavent.settings.ProfileCache
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2200dp")
class Capability41StructureTest {
    private fun nodes(view: View): List<SemanticsNode> {
        if (view.javaClass.simpleName == "AndroidComposeView") {
            val method = view.javaClass.getMethod("getSemanticsOwner").apply { isAccessible = true }
            return flatten((method.invoke(view) as SemanticsOwner).rootSemanticsNode)
        }
        return if (view is ViewGroup) (0 until view.childCount).flatMap { nodes(view.getChildAt(it)) } else emptyList()
    }

    private fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)

    private fun checkScreen(
        content: @Composable () -> Unit,
        check: (List<SemanticsNode>) -> Unit,
    ) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val host = FreshRecomposerHost(activity) { ClaventTheme(AppSettings.Theme.DARK) { content() } }
        try {
            repeat(3) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                host.frame()
            }
            check(nodes(activity.window.decorView))
        } finally {
            host.dispose()
            controller.destroy()
        }
    }

    private fun SemanticsNode.has(label: Int): Boolean {
        val text = RuntimeEnvironment.getApplication().getString(label)
        return config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
    }

    private fun SemanticsNode.click() {
        assertTrue(config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
    }

    @Test fun overview() {
        var applied = false
        val actions = Sample41.actions.copy(apply = { applied = true })
        checkScreen({ Capabilities41Content(Sample41.page, actions) }) { nodes ->
            assertTrue(nodes.any { it.has(R.string.profile_chat_tools) })
            nodes.first { it.has(R.string.profile_apply) }.click()
            assertTrue(applied)
        }
    }

    @Test fun unknownIsTestable() {
        var tested: ProfileModel? = null
        checkScreen({ Sample41.Picker { tested = it } }) { nodes ->
            assertTrue(nodes.any { it.has(R.string.profile_fit) })
            nodes.first { it.has(R.string.profile_try) }.click()
            assertEquals(Sample41.custom, tested)
        }
    }

    @Test fun overrideSwitches() {
        var changed: ModelFeature? = null
        val actions = Sample41.actions.copy(override = { feature, _ -> changed = feature })
        checkScreen({ ModelProfile41Content(Sample41.custom, actions) }) { nodes ->
            assertTrue(nodes.any { it.has(R.string.profile_path) })
            val switches = nodes.filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
            assertEquals(profileFeatures(Sample41.custom).size, switches.size)
            switches.first().click()
            assertEquals(ModelFeature.VISION, changed)
        }
    }

    @Test fun cacheSurvivesReopenAndRefresh() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("profiles-test", 0)
        val cache = ProfileCache(prefs)
        val flag = ModelFeature.VISION
        cache.update("p", "m") { it.copy(overrides = mapOf(flag to false), probes = mapOf(flag to true)) }
        cache.scanned("p", mapOf("m" to ModelProfile(contextTokens = 8192)))
        val loaded = ProfileCache(prefs).all.value.getValue("p").getValue("m")
        assertEquals(false, loaded.overrides[flag])
        assertEquals(true, loaded.probes[flag])
        assertEquals(8192, loaded.contextTokens)
        assertTrue(requireNotNull(loaded.scannedAt) > 0)
    }
}
