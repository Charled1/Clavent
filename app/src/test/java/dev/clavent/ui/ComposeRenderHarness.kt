package dev.clavent.ui

import android.content.Context
import android.content.res.Configuration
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import org.junit.Assert.fail
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import java.time.Duration
import java.util.Locale

/**
 * Hosts Compose content under Robolectric (via [FreshRecomposerHost]) and reads its semantics tree:
 * the behaviour-test stand-in for tests that used to grep composable sources for strings. Mirrors the
 * helpers in TaskRunningStructureTest / PcConnectRowsTest.
 */
internal class ComposeRenderHarness {
    private var controller: org.robolectric.android.controller.ActivityController<*>? = null
    private var host: FreshRecomposerHost? = null

    /** Window roots that existed before this test rendered (leftovers of other test classes). */
    private var foreignRoots: Set<View> = emptySet()

    fun idleMain() {
        val looper = Shadows.shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idle()
        host?.frame()
        looper.idleFor(Duration.ofMillis(32))
        looper.idle()
    }

    fun render(content: @Composable () -> Unit): ComponentActivity {
        foreignRoots = windowRoots().toSet()
        val built = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller = built
        val activity = built.get()
        host = FreshRecomposerHost(activity) { ClaventTheme(AppSettings.Theme.DARK) { content() } }
        idleMain()
        return activity
    }

    fun dispose() {
        host?.dispose()
        host = null
        controller?.destroy()
        controller = null
        idleMain()
    }

    private fun windowRoots(): List<View> {
        val globalClass = Class.forName("android.view.WindowManagerGlobal")
        val instance = globalClass.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)
        val roots = globalClass.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<*>
        return roots.filterIsInstance<View>()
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

    /** Every text a screen reader would read on this screen, in tree order. */
    fun allTexts(activity: ComponentActivity): List<String> = collect(activity) { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } }

    /** The descriptions of what is drawn and not written. */
    fun allSpoken(activity: ComponentActivity): List<String> = collect(activity) { node -> node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } }

    private fun collect(
        activity: ComponentActivity,
        of: (SemanticsNode) -> List<String>,
    ): List<String> {
        fun all(node: SemanticsNode): List<String> = of(node) + node.children.flatMap(::all)
        return ownersOf(activity).flatMap { all(it.rootSemanticsNode) }
    }

    /** Taps the control that carries [text], or is described by it, as a screen reader would. */
    fun click(
        activity: ComponentActivity,
        text: String,
        /** The one in the window opened last: a question's own button, not the line behind it that has the same word. */
        onTop: Boolean = false,
    ) {
        fun find(node: SemanticsNode): SemanticsNode? {
            val said = node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
            val here = text in said + node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
            return if (here && node.config.contains(SemanticsActions.OnClick)) node else node.children.firstNotNullOfOrNull(::find)
        }
        val found = ownersOf(activity).mapNotNull { find(it.rootSemanticsNode) }
        val node = if (onTop) found.lastOrNull() else found.firstOrNull()
        if (node == null) fail("nothing to tap with text $text; texts=${allTexts(activity)}")
        node?.config?.get(SemanticsActions.OnClick)?.action?.invoke()
        idleMain()
    }

    /** Writes [text] into the field labelled [label]. */
    fun type(
        activity: ComponentActivity,
        label: String,
        text: String,
    ) {
        fun words(node: SemanticsNode): List<String> =
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } + node.children.flatMap(::words)

        fun find(node: SemanticsNode): SemanticsNode? = node.takeIf { SemanticsActions.SetText in it.config && label in words(it) } ?: node.children.firstNotNullOfOrNull(::find)
        val field = ownersOf(activity).firstNotNullOfOrNull { find(it.rootSemanticsNode) } ?: throw AssertionError("no field $label")
        activity.runOnUiThread { field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text)) }
        idleMain()
    }

    /** Taps the word [word] inside a sentence, which is a link in one text and not a control of its own. */
    fun clickWord(
        activity: ComponentActivity,
        word: String,
    ) {
        fun links(node: SemanticsNode): List<LinkAnnotation> =
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.flatMap { text ->
                text.getLinkAnnotations(0, text.length).filter { text.substring(it.start, it.end) == word }.map { it.item }
            } + node.children.flatMap(::links)
        val link = ownersOf(activity).flatMap { links(it.rootSemanticsNode) }.firstOrNull()
        if (link == null) fail("no word $word to tap; texts=${allTexts(activity)}")
        link?.linkInteractionListener?.onClick(link)
        idleMain()
    }

    fun assertTextShown(
        activity: ComponentActivity,
        text: String,
    ) {
        // Screens load off the main thread (produceState + Dispatchers.IO): pump frames until the
        // text appears or a real-time deadline passes, so a loaded full suite does not race the load.
        var texts: List<String> = emptyList()
        val deadline = System.currentTimeMillis() + WAIT_MS
        do {
            idleMain()
            texts = allTexts(activity)
            if (text in texts) return
            Thread.sleep(POLL_MS)
        } while (System.currentTimeMillis() < deadline)
        fail("no node with text $text; texts=$texts")
    }

    /** The other way round: a changed setting reaches the page through a flow, which may need more than one frame. */
    fun assertTextGone(
        activity: ComponentActivity,
        text: String,
    ) {
        val deadline = System.currentTimeMillis() + WAIT_MS
        do {
            if (text !in allTexts(activity)) return
            Thread.sleep(POLL_MS)
        } while (System.currentTimeMillis() < deadline)
        fail("still shown: $text")
    }
}

/** A context whose resources resolve in [locale] (the behaviour-level check behind the old XML scans). */
internal fun localizedContext(locale: Locale): Context {
    val base: Context = RuntimeEnvironment.getApplication()
    val config = Configuration(base.resources.configuration)
    config.setLocale(locale)
    return base.createConfigurationContext(config)
}

private const val WAIT_MS = 5_000L
private const val POLL_MS = 20L
