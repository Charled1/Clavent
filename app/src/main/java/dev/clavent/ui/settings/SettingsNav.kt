package dev.clavent.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Opens a settings page from inside a page (About's release-notes row); provided by the settings host
 * next to the search focus, so page bodies keep their signatures. The default opens nothing.
 */
val LocalOpenSettingsPage = staticCompositionLocalOf<(SettingsPage) -> Unit> { {} }

internal val LocalSettingsNav = staticCompositionLocalOf<SettingsNav> { error("Missing settings navigation") }

/** Settings' own page stack over the home; back pops one page. Observable by Compose. */
class SettingsNav {
    private data class Entry(
        val page: SettingsPage,
        val providerId: String? = null,
        val capabilities: Boolean = false,
        val profile: dev.clavent.engine.DshRoute? = null,
        val part: SettingsPart? = null,
        val scroll: ScrollState = ScrollState(0),
    )

    private val pages = mutableStateListOf<Entry>()

    private var homeScroll by mutableStateOf(ScrollState(0))

    /** How far the open list or page is scrolled. Each keeps its own, so back finds the list where it was left. */
    val scroll: ScrollState get() = pages.lastOrNull()?.scroll ?: homeScroll

    /** No page is open. */
    val atHome: Boolean get() = pages.isEmpty()

    val stack: List<SettingsPage> get() = pages.map { it.page }

    val current: SettingsPage? get() = pages.lastOrNull()?.page

    /** The part of the current page that stands open; null on the page itself. */
    val part: SettingsPart? get() = pages.lastOrNull()?.part

    val providerId: String? get() = pages.lastOrNull()?.providerId

    /** Something stands open over the first page. */
    val deep: Boolean get() = pages.size > 1

    val capabilities: Boolean get() = pages.lastOrNull()?.capabilities == true
    val profile: dev.clavent.engine.DshRoute? get() = pages.lastOrNull()?.profile

    /** Opens one of the parts behind the rows of the current page; back leads to the page. */
    fun openPart(part: SettingsPart) {
        if (current == part.page && this.part != part) pages.add(Entry(part.page, part = part))
    }

    fun openCapabilities(route: dev.clavent.engine.DshRoute? = null) {
        if (current == SettingsPage.MODELS) {
            pages.add(Entry(SettingsPage.MODELS, capabilities = true, profile = route))
        }
    }

    fun openProvider(id: String) {
        if (current == SettingsPage.MODELS && providerId == null) {
            pages.add(Entry(SettingsPage.MODELS, id))
        }
    }

    /** E8: the row title a search result asked for on the current page (scrolled to and highlighted); null otherwise. */
    var focus by mutableStateOf<String?>(null)
        private set

    /** The area a page was opened from (an area's gear icon); back from that page returns there, not to Settings home. */
    private var origin: dev.clavent.ui.nav.Destination? = null

    /**
     * [from]: opened from that area, so the stack starts afresh with [page] and back leads there (Orion t3). [part]: the
     * part of the page the wanted row stands in.
     */
    fun open(
        page: SettingsPage,
        focus: String? = null,
        from: dev.clavent.ui.nav.Destination? = null,
        part: SettingsPart? = null,
    ) {
        if (from != null) {
            pages.clear()
            origin = from
        } else if (pages.isEmpty()) {
            origin = null
        }
        when {
            current != page -> pages.add(Entry(page))
            providerId != null || capabilities || this.part != null -> back()
        }
        if (part != null) openPart(part)
        this.focus = focus
    }

    /** After [back] emptied the stack: the area to return to, given once; null means stay on Settings home. */
    fun exit(): dev.clavent.ui.nav.Destination? {
        if (!atHome) return null
        return origin.also { origin = null }
    }

    /** Pops one page; false when already at the Settings home (the caller then leaves Settings). */
    fun back(): Boolean {
        if (atHome) return false
        pages.removeAt(pages.lastIndex)
        focus = null
        return true
    }

    fun reset() {
        pages.clear()
        homeScroll = ScrollState(0)
        origin = null
        focus = null
    }

    companion object {
        /** The Settings sub-page a deep link opens, or null: only the segments below name one. */
        fun settingsPageFor(data: String?): SettingsPage? =
            when (dev.clavent.tools.apps.deepLinkSegment(data)?.lowercase()) {
                "mcp-skills", "skills" -> SettingsPage.MCP_SKILLS
                "gaps" -> SettingsPage.GAPS
                "own-tools" -> SettingsPage.OWN_TOOLS
                "exam" -> SettingsPage.EXAM
                "mail" -> SettingsPage.MAIL
                else -> null
            }

        /** A fresh stack for a launch: an `clavent://open/mcp-skills` link opens that page straight away. */
        fun deepLinked(data: String?): SettingsNav = SettingsNav().apply { settingsPageFor(data)?.let { open(it) } }
    }
}

/** What a Back press inside Settings does: stay (a page was popped) or go to a destination. */
sealed interface SettingsBack {
    data object Stay : SettingsBack

    data class Go(val to: dev.clavent.ui.nav.Destination) : SettingsBack
}

/**
 * One rule for every Back press in Settings, whichever handler gets it (Orion t6 A6: the activity's handler jumped to
 * chat over an open page): pop the page and return to its area if it came from one, else leave to [parent].
 */
fun SettingsNav.onBackKey(parent: dev.clavent.ui.nav.Destination): SettingsBack {
    if (!back()) return SettingsBack.Go(parent)
    return exit()?.let { SettingsBack.Go(it) } ?: SettingsBack.Stay
}

/** Applies [onBackKey] for a Back press: stay when a page was popped, else go to the returned destination. */
fun SettingsNav.applyBackKey(
    parent: dev.clavent.ui.nav.Destination,
    go: (dev.clavent.ui.nav.Destination) -> Unit,
) {
    when (val b = onBackKey(parent)) {
        SettingsBack.Stay -> Unit
        is SettingsBack.Go -> go(b.to)
    }
}
