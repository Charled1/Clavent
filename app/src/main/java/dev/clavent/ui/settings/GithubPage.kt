package dev.clavent.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.github.GithubApp
import dev.clavent.github.GithubState
import dev.clavent.github.GithubTrouble
import dev.clavent.mcp.VaultRef
import dev.clavent.support.Star
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import dev.clavent.update.UpdateChannel
import kotlinx.coroutines.launch

internal class GithubActs(
    val signIn: () -> Unit = {},
    val cancel: () -> Unit = {},
    /** Copies the code and opens the page it is typed on. */
    val type: (String) -> Unit = {},
    val link: (Boolean) -> Unit = {},
    val permission: () -> Unit = {},
    val signOut: () -> Unit = {},
    /** Opens the project a fix made here goes to. */
    val project: () -> Unit = {},
)

/** Bağlantılar → GitHub (ADR-0129): signing in through the browser, and whether the agent may use it. */
@Composable
internal fun GithubPage(app: ClaventApp) {
    val state by app.github.state.collectAsState()
    val servers by app.mcpSkills.servers.collectAsState()
    val busy by app.chat.anyBusy.collectAsState()
    val context = LocalContext.current
    val linked = servers.any { it.enabled && it.auth == VaultRef.GITHUB }
    LaunchedEffect(Unit) { app.github.check() }
    GithubView(
        state ?: return,
        linked = linked,
        busy = busy,
        GithubActs(
            // A server still linked from an earlier sign-in gets the new key at once.
            signIn = { app.github.begin(app.scope) { if (linked) app.mcpSkills.setGithub(true) } },
            cancel = app.github::cancel,
            type = { code ->
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("GitHub", code))
                context.browse(GithubApp.DEVICE_PAGE)
            },
            link = { app.mcpSkills.setGithub(it) },
            project = { context.browse(Star.URL) },
            permission = { context.browse(GithubApp.permissionPage()) },
            // The server goes first: while the agent works nothing changes, and the engine never keeps a server without its key.
            signOut = { if (app.mcpSkills.setGithub(false)) app.scope.launch { app.github.signOut() } },
        ),
    )
}

private fun Context.browse(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

@Composable
internal fun GithubView(
    state: GithubState,
    linked: Boolean,
    busy: Boolean,
    acts: GithubActs,
) = Column(Modifier.fillMaxWidth()) {
    when (state) {
        GithubState.Unset -> {
            MoneyHeadline(stringResource(R.string.github_head_unset))
            MoneyText(stringResource(R.string.github_text_unset))
        }
        is GithubState.Out -> GithubDoorstep(state.trouble, starting = false, acts)
        GithubState.Starting -> GithubDoorstep(null, starting = true, acts)
        is GithubState.Waiting -> GithubCode(state.code.user, acts)
        is GithubState.In -> GithubIn(state.login, linked, busy, acts)
    }
    // Always in sight, signed in or not: the user must know beforehand where a pull request of theirs is opened.
    MoneyHeadline(stringResource(R.string.contribute_where))
    PlainDoor("github.com/${UpdateChannel.REPO}", stringResource(R.string.contribute_where_text), last = true) { acts.project() }
}

@Composable
private fun GithubDoorstep(
    trouble: GithubTrouble?,
    starting: Boolean,
    acts: GithubActs,
) {
    MoneyHeadline(stringResource(if (trouble == GithubTrouble.ENDED) R.string.github_head_ended else R.string.github_head_out))
    MoneyText(stringResource(R.string.github_text_out))
    trouble?.let { Text(stringResource(why(it)), Modifier.padding(top = Space.md), style = MaterialTheme.typography.bodyLarge, color = Cp.colors.warn) }
    CpButton(stringResource(R.string.github_sign_in), acts.signIn, Modifier.fillMaxWidth().padding(top = Space.lg), busy = starting)
    MoneyNote(stringResource(R.string.github_note), Modifier.padding(top = Space.md))
}

@Composable
private fun GithubCode(
    code: String,
    acts: GithubActs,
) {
    MoneyHeadline(stringResource(R.string.github_head_code))
    MoneyText(stringResource(R.string.github_text_code))
    SelectionContainer(Modifier.padding(vertical = Space.lg)) {
        Text(code, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace, color = Cp.colors.labelPrimary)
    }
    CpButton(stringResource(R.string.github_open), { acts.type(code) }, Modifier.fillMaxWidth())
    CpButton(stringResource(R.string.dialog_cancel), acts.cancel, Modifier.fillMaxWidth().padding(top = Space.sm), primary = false)
    MoneyNote(stringResource(R.string.github_code_note), Modifier.padding(top = Space.md))
}

@Composable
private fun GithubIn(
    login: String,
    linked: Boolean,
    busy: Boolean,
    acts: GithubActs,
) {
    MoneyHeadline(if (login.isBlank()) stringResource(R.string.github_head_in_unnamed) else stringResource(R.string.github_head_in, login))
    if (busy) MoneyText(stringResource(R.string.mcp_skills_busy))
    Column(Modifier.padding(top = Space.lg)) {
        PlainSwitch(stringResource(R.string.github_link), stringResource(R.string.github_link_text), linked, enabled = !busy) { acts.link(it) }
        PlainDoor(stringResource(R.string.github_permission), stringResource(R.string.github_permission_text), last = true) { acts.permission() }
    }
    CpButton(stringResource(R.string.github_sign_out), acts.signOut, Modifier.fillMaxWidth().padding(top = Space.lg), primary = false, enabled = !busy)
    MoneyNote(stringResource(R.string.github_note), Modifier.padding(top = Space.md))
}

/** What the row on the Bağlantılar page says. */
@Composable
internal fun githubDoor(state: GithubState?): String =
    when {
        state is GithubState.In && state.login.isNotBlank() -> "@${state.login}"
        state is GithubState.In -> stringResource(R.string.mail_open)
        else -> stringResource(R.string.github_door_none)
    }

private fun why(trouble: GithubTrouble): Int =
    when (trouble) {
        GithubTrouble.NETWORK -> R.string.github_why_network
        GithubTrouble.LATE -> R.string.github_why_late
        GithubTrouble.DENIED -> R.string.github_why_denied
        GithubTrouble.SETUP -> R.string.github_why_setup
        GithubTrouble.ENDED -> R.string.github_why_ended
    }
