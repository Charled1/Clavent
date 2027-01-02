package dev.clavent.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.clavent.ClaventApp
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolRegistry
import dev.clavent.ui.nav.Destination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import dev.clavent.proactive.R as PR

/** Everything a draft card can ask for; the host wires each one to the existing feed and chat paths. */
internal data class DraftActions(
    val onOpen: (DraftActionView) -> Unit,
    val onEdit: (DraftActionView) -> Unit,
    val onCallBack: (DraftActionView) -> Unit,
    val onDismiss: (DraftActionView) -> Unit,
    val onDismissAll: () -> Unit,
    /** Runs a draft's concrete tool call (reply / reminder) through phone-mcp; the policy path decides. */
    val onExecute: (DraftActionView, String) -> Unit = { _, _ -> },
)

/**
 * The Proactive destination opens the replies page from a feed row. Both are built from the
 * same cards. Opening a draft sends its prompt
 * through the chat (the engine's tools and the approval card still decide every outward action); editing
 * only fills the composer via the existing chat draft handoff, and nothing is sent.
 */
@Composable
fun DraftsScreen(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val cards by app.proactiveFeed.cards.collectAsState()
    val drafts = remember(cards) { draftActionsOf(cards) }
    var showDrafts by remember { mutableStateOf(false) }
    val executeResults = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    BackHandler(enabled = showDrafts) { showDrafts = false }
    val approvals by app.approvals.pending.collectAsState()
    SharedApproval(approvals.firstOrNull(), app.approvals, dialog = true)
    if (showDrafts) {
        DraftsContent(
            drafts,
            DraftActions(
                onOpen = { view ->
                    view.prompt?.let {
                        app.chat.openMain()
                        app.chat.send(it)
                        onNavigate(Destination.CHAT)
                    }
                },
                onEdit = { view ->
                    view.prompt?.let {
                        app.chatDraft.offer(it)
                        onNavigate(Destination.CHAT)
                    }
                },
                onCallBack = { view ->
                    view.callNumber?.let {
                        runCatching { context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$it"))) }
                    }
                },
                onDismiss = { view -> app.proactiveFeed.dismiss(view.id) },
                onDismissAll = { drafts.forEach { app.proactiveFeed.dismiss(it.id) } },
                onExecute = { view, text ->
                    runDraftExecute(app, view, text, scope, executeResults)
                },
            ),
            onBack = { showDrafts = false },
            onOpenSettings = onOpenSettings,
            executeResults = executeResults,
        )
    } else {
        ProactiveScreen(
            app,
            onNavigate = onNavigate,
            onOpenSettings = onOpenSettings,
            onBack = onBack,
            onOpenDrafts = { showDrafts = true },
        )
    }
}

/**
 * Runs one draft's call through the live handler (the policy path): a changed world dismisses the draft, anything
 * else leaves its first line as the card's result. No handler yet means the draft stays and says so.
 */
private fun runDraftExecute(
    app: ClaventApp,
    view: DraftActionView,
    text: String,
    scope: CoroutineScope,
    results: MutableMap<String, String>,
) {
    val handler = ToolRegistry.liveHandler
    val call = view.executeCall(text)
    if (call == null || handler == null) {
        results[view.id] = app.getString(PR.string.draft_tool_unavailable)
        return
    }
    scope.launch {
        val result = handler.call(call.first, call.second)
        if (result.effect == Effect.CHANGED) {
            app.proactiveFeed.dismiss(view.id)
        } else {
            results[view.id] = result.text.lineSequence().first()
        }
    }
}
