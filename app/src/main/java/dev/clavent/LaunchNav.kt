package dev.clavent

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import dev.clavent.pc.PcLink
import dev.clavent.quick.EntryIntents
import dev.clavent.tools.apps.OpenScreens
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.settings.SettingsPage

/** What a launch intent carries: the link data, the legacy tab extra, the action and the entry extras. */
data class LaunchIntent(
    val data: String?,
    val tabExtra: String?,
    val action: String?,
    val allowNewChat: Boolean,
    val budgetTab: Int,
    val proposalRaw: String?,
    val strategyRaw: String? = null,
)

/**
 * A navigation request resolved from a launch intent: a destination the user (or a link) asked for,
 * the Settings sub-page it names, and the entry extras that ride along. Anything unrecognised is
 * null here — a launch intent never becomes a message, an action or a tool call. [seq] separates
 * repeated warm deliveries of the same request; the cold path leaves it 0.
 */
data class NavRequest(
    val destination: Destination?,
    val settingsPage: SettingsPage?,
    val newChat: Boolean,
    val budgetTab: Int,
    val proposalId: String?,
    val strategyId: String? = null,
    val seq: Long = 0L,
) {
    /** True when the intent actually asked to navigate somewhere (the warm path applies only then). */
    val hasExplicitNavigation: Boolean get() = destination != null || newChat
}

/** Resolves launch intents for `MainActivity`, cold (`onCreate`) and warm (`onNewIntent`) alike. */
object LaunchNav {
    /**
     * The one strict resolution both paths share: an `clavent://open/<screen>` link (scheme, host and
     * first segment allowlisted; query, fragment and extras never act), else the `tab` extra's
     * legacy names, else a fresh-chat action. [LaunchIntent.allowNewChat] is false only when a saved
     * state is being restored, so a recreated activity does not start a new chat from its old intent.
     */
    fun resolve(intent: LaunchIntent): NavRequest {
        val fresh = intent.allowNewChat && intent.action == MainActivity.ACTION_NEW_CHAT
        val asked =
            if (fresh) {
                Destination.CHAT
            } else {
                Destination.PC.takeIf { PcLink.parse(intent.data) != null }
                    ?: MainActivity.deepLinkDestination(intent.data)
                    ?: intent.tabExtra?.let(MainActivity::destinationOf)
            }
        // Bugün lives on the home page, and that is the page of a chat with nothing in it.
        val home = asked == Destination.TODAY
        val newChat = fresh || (home && intent.allowNewChat)
        return NavRequest(
            destination = if (home) Destination.CHAT else asked,
            settingsPage = if (newChat) null else SettingsNav.settingsPageFor(intent.data),
            newChat = newChat,
            budgetTab = intent.budgetTab.takeIf { it in 0..MainActivity.BUDGET_TAB_INVEST } ?: 0,
            proposalId = EntryIntents.proposalId(intent.proposalRaw),
            strategyId = EntryIntents.proposalId(intent.strategyRaw),
        )
    }

    /** Where a warm request takes the already-open app; null keeps the screen it is on. */
    fun warmDestination(request: NavRequest): Destination? {
        return if (request.newChat) Destination.CHAT else request.destination
    }

    /** The `clavent://open/<screen>` link for an allowlisted screen id (the `app_open_screen` path). */
    fun openScreenLink(screenId: String): String? {
        return screenId.takeIf { it in OpenScreens.ids }?.let { "clavent://open/$it" }
    }
}

/** One place of the app: a destination, and inside Settings its page. */
data class NavPlace(
    val destination: Destination,
    val settingsPage: SettingsPage?,
)

/** What the main screen shows now, kept by `MainActivity`: a tool that opens a screen looks here instead of assuming. */
object OnScreen {
    @Volatile var place: NavPlace? = null

    @Volatile var resumed = false

    fun shows(request: NavRequest): Boolean {
        val now = place ?: return false
        return resumed && now.destination == request.destination && (request.settingsPage == null || now.settingsPage == request.settingsPage)
    }
}

/** The composition's answers to a warm request: start a chat, land on a destination, set entry extras. */
data class WarmActions(
    val onNewChat: () -> Unit,
    val onDestination: (Destination) -> Unit,
    val onBudgetTab: (Int) -> Unit,
    val onProposalId: (String?) -> Unit,
    val onStrategyId: (String?) -> Unit,
)

/**
 * Applies a warm [NavRequest] to the composition in place: a new chat, the destination, the Settings
 * sub-page, and the Budget/Futures entry extras — the same end state a cold launch of that intent
 * would show, without recreating the activity (whose saved-state restore swallowed the request).
 */
@Composable
fun WarmNavEffect(
    request: NavRequest?,
    settingsNav: SettingsNav,
    actions: WarmActions,
) {
    LaunchedEffect(request?.seq) {
        if (request == null) return@LaunchedEffect
        if (request.newChat) actions.onNewChat()
        val page = request.settingsPage
        if (page != null) {
            settingsNav.reset()
            settingsNav.open(page)
        } else if (request.destination == Destination.SETTINGS) {
            settingsNav.reset()
        }
        LaunchNav.warmDestination(request)?.let(actions.onDestination)
        actions.onBudgetTab(request.budgetTab)
        actions.onProposalId(request.proposalId)
        actions.onStrategyId(request.strategyId)
    }
}
