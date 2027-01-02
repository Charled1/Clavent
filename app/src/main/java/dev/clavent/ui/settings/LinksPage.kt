package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.github.GithubState
import dev.clavent.pc.PcState
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.settings.HealthInputs
import dev.clavent.settings.HealthIssue
import dev.clavent.ui.theme.Space

/** What the "Bağlantılar" page says. */
internal class LinksUi(
    val health: HealthInputs,
    val backend: PrivilegedBackendChoice,
    val servers: Int,
    val mails: Int,
    /** When the engine last fell over and why, or null. */
    val lastCrash: String?,
    val github: GithubState? = null,
    val pc: PcState = PcState(),
)

internal class LinksActs(
    val fix: (HealthIssue) -> Unit = {},
    val backend: (PrivilegedBackendChoice) -> Unit = {},
    val page: (SettingsPage) -> Unit = {},
)

@Composable
internal fun LinksPage(
    app: ClaventApp,
    health: HealthInputs,
    onFix: (HealthIssue) -> Unit,
    onPage: (SettingsPage) -> Unit,
) {
    val backend by app.settings.privilegedBackend.collectAsState()
    val servers by app.mcpSkills.servers.collectAsState()
    val mails by app.mail.all.collectAsState()
    val github by app.github.state.collectAsState()
    val pc by app.pc.desk.state.collectAsState()
    LaunchedEffect(Unit) {
        app.mail.load()
        app.github.open()
    }
    LinksView(LinksUi(health, backend, servers.count { it.enabled }, mails.orEmpty().size, null, github, pc), LinksActs(onFix, app.settings::setPrivilegedBackend, onPage))
}

/** Bağlantılar (maketler-13): only what is cut takes room, each with the one thing that mends it; what works is one sentence. */
@Composable
internal fun LinksView(
    ui: LinksUi,
    acts: LinksActs,
) {
    val cut = cutWays(ui.health)
    var asking by rememberSaveable { mutableStateOf(false) }
    Column {
        PageSaid(
            listOf(
                said(
                    (
                        if (cut.isEmpty()) {
                            stringResource(R.string.links_say_all)
                        } else {
                            pluralStringResource(R.plurals.links_say_cut, cut.size, cut.size)
                        }
                    ) + " " + stringResource(R.string.control_by),
                    stringResource(backendWord(ui.backend)),
                ) { asking = true },
            ),
        )
        cut.forEach { way ->
            PlainState(
                cutSentence(way, ui.health),
                stringResource(R.string.links_cannot, stringResource(way.cannotRes())),
                warn = true,
                action = fixLabel(way, ui.health.shizuku).takeIf { fixable(way, ui.health) },
            ) { acts.fix(way.issue) }
        }
        PlainDoor(stringResource(SettingsPage.ACCOUNTS.title), stringResource(R.string.social_door)) { acts.page(SettingsPage.ACCOUNTS) }
        PlainDoor(
            stringResource(SettingsPage.MAIL.title),
            if (ui.mails == 0) stringResource(R.string.mail_door_none) else pluralStringResource(R.plurals.mail_door, ui.mails, ui.mails),
        ) { acts.page(SettingsPage.MAIL) }
        PlainDoor(stringResource(SettingsPage.PC.title), dev.clavent.ui.pc.pcSays(ui.pc)) { acts.page(SettingsPage.PC) }
        PlainDoor(stringResource(SettingsPage.GITHUB.title), githubDoor(ui.github)) { acts.page(SettingsPage.GITHUB) }
        PlainDoor(
            stringResource(SettingsPage.MCP_SKILLS.title),
            if (ui.servers == 0) stringResource(R.string.links_no_pc) else pluralStringResource(R.plurals.settings_home_servers, ui.servers, ui.servers),
        ) { acts.page(SettingsPage.MCP_SKILLS) }
        val works = Way.entries.size - cut.size
        PlainDoor(stringResource(SettingsPage.PHONE_CONTROL.title), if (cut.isEmpty()) stringResource(R.string.links_works_all) else pluralStringResource(R.plurals.links_works, works, works)) {
            acts.page(SettingsPage.PHONE_CONTROL)
        }
        PlainDoor(stringResource(SettingsPage.DIAGNOSTICS.title), ui.lastCrash ?: stringResource(R.string.links_engine_desc), last = true) {
            acts.page(SettingsPage.DIAGNOSTICS)
        }
    }
    if (asking) {
        AskSheet(stringResource(R.string.links_ask_backend), { asking = false }) {
            BackendWays(ui.backend) {
                asking = false
                acts.backend(it)
            }
        }
    }
}

/** The three ways an Android command can run. */
@Composable
internal fun BackendWays(
    chosen: PrivilegedBackendChoice,
    onPick: (PrivilegedBackendChoice) -> Unit,
) = Column {
    BACKENDS.forEachIndexed { i, (choice, _, name) -> AskChoice(stringResource(name), null, choice == chosen, last = i == BACKENDS.lastIndex) { onPick(choice) } }
    MoneyNote(stringResource(R.string.settings_privileged_backend_desc), Modifier.padding(top = Space.sm))
}
