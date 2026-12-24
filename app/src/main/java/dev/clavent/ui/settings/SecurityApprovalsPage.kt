package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.policy.ApprovalGrantsStore
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.searchAnchor
import kotlinx.coroutines.delay

private const val QUIET_TICK_MS = 20_000L

/** What the "Neyi sorarım" page says. */
internal class AskUi(
    /** 0 asks before every change, 1 asks before the weighty ones, 2 asks only for payments ([approvalModeIndex]). */
    val mode: Int,
    /** Whole minutes left in which message and screen approvals pass unasked; 0 when none runs. */
    val unaskedMinutes: Int,
    val grants: Int,
)

internal class AskActs(
    val mode: (Int) -> Unit = {},
    val page: (SettingsPage) -> Unit = {},
    val part: (SettingsPart) -> Unit = {},
)

/** Neyi sorarım (maketler-13): the approval mode as one sentence, and four rows behind it. The chat's chips change the same mode. */
@Composable
fun SecurityApprovalsPage(
    app: ClaventApp,
    resumed: Int,
) {
    val nav = LocalSettingsNav.current
    when (nav.part) {
        SettingsPart.ASK_LOCKS -> LocksPart(app)
        SettingsPart.ASK_NEVER -> HardlineCard()
        else -> {
            val mode by app.settings.workMode.collectAsState()
            val full by app.approvals.fullActive.collectAsState()
            val store = ApprovalGrantsStore.shared(LocalContext.current)
            val grants by store.actives.collectAsState()
            val mini by store.miniActives.collectAsState()
            LaunchedEffect(resumed) { store.refresh() }
            val minutes = remember(resumed) { quietLeftMinutes(app.approvals.quiet.remainingMs()) }
            AskView(
                AskUi(approvalModeIndex(mode, full), minutes, grants.size + mini.size),
                AskActs({ applyApprovalMode(app, it) }, { nav.open(it) }, nav::openPart),
            )
        }
    }
}

@Composable
internal fun AskView(
    ui: AskUi,
    acts: AskActs,
) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column {
        PageSaid(
            listOfNotNull(
                said(
                    stringResource(
                        when (ui.mode) {
                            0 -> R.string.home_say_ask
                            1 -> R.string.home_say_weighty
                            else -> R.string.home_say_full
                        },
                    ),
                    stringResource(if (ui.mode == 0) R.string.home_word_ask else R.string.home_word_unasked),
                ) { asking = true },
                // With full approval those are not asked anyway.
                if (ui.unaskedMinutes > 0 && ui.mode < 2) {
                    said(
                        stringResource(R.string.home_say_minutes),
                        pluralStringResource(R.plurals.home_word_minutes, ui.unaskedMinutes, ui.unaskedMinutes),
                    ) { acts.page(SettingsPage.APPROVALS) }
                } else {
                    null
                },
            ),
            Modifier.searchAnchor(stringResource(R.string.security_approval_mode)),
        )
        MoneyText(stringResource(R.string.ask_always), Modifier.padding(bottom = Space.md))
        PlainDoor(
            stringResource(R.string.grants_active),
            if (ui.grants == 0) stringResource(R.string.ask_no_grants) else pluralStringResource(R.plurals.ask_grants, ui.grants, ui.grants),
        ) { acts.page(SettingsPage.APPROVALS) }
        PlainDoor(stringResource(R.string.ask_part_locks), stringResource(R.string.ask_part_locks_text)) { acts.part(SettingsPart.ASK_LOCKS) }
        PlainDoor(stringResource(R.string.agent_limits_title), stringResource(R.string.ask_limits_text)) { acts.page(SettingsPage.AGENT_LIMITS) }
        PlainDoor(stringResource(R.string.security_hardline_header), last = true) { acts.part(SettingsPart.ASK_NEVER) }
    }
    if (asking) {
        AskSheet(stringResource(R.string.ask_which), { asking = false }) {
            ModeWays(ui.mode) {
                asking = false
                acts.mode(it)
            }
        }
    }
}

/** The three ways of asking, each with what still comes to the user. */
@Composable
internal fun ModeWays(
    mode: Int,
    onPick: (Int) -> Unit,
) {
    val ways =
        listOf(
            R.string.home_mode_ask to R.string.ask_mode_every_text,
            R.string.home_mode_weighty to R.string.ask_mode_weighty_text,
            R.string.home_mode_full to R.string.ask_mode_full_text,
        )
    ways.forEachIndexed { i, (title, text) -> AskChoice(stringResource(title), stringResource(text), i == mode, last = i == ways.lastIndex) { onPick(i) } }
}

/** Kilit ve parolalar: opening the phone's lock, filling app passwords, and offering the code of an SMS. */
@Composable
private fun LocksPart(app: ClaventApp) {
    val otp by app.settings.otpOffer.collectAsState()
    Column {
        ScreenUnlockSection(app)
        AppPasswordsSection(app)
        PlainSection(stringResource(R.string.ask_codes)) {
            PlainSwitch(stringResource(R.string.settings_otp_offer), stringResource(R.string.settings_otp_offer_desc), otp, last = true, onChange = app.settings::setOtpOffer)
        }
    }
}

/** The ten minutes in which message and screen approvals are not asked, counting down while the page is open. */
@Composable
internal fun QuietWindowCard(app: ClaventApp) {
    val quiet = app.approvals.quiet
    var active by remember { mutableStateOf(quiet.remainingMs() > 0L) }
    var leftMin by remember { mutableIntStateOf(quietLeftMinutes(quiet.remainingMs())) }
    LaunchedEffect(active) {
        if (active) {
            while (true) {
                delay(QUIET_TICK_MS)
                leftMin = quietLeftMinutes(quiet.remainingMs())
                if (leftMin <= 0) {
                    active = false
                    break
                }
            }
        }
    }
    QuietWindowLine(active, leftMin) { want ->
        if (want) {
            quiet.start()
            leftMin = quietLeftMinutes(quiet.remainingMs())
            active = true
        } else {
            quiet.clear()
            active = false
        }
    }
}

/** Ten minutes in which message and screen approvals are not asked; what is still asked is said with it. */
@Composable
internal fun QuietWindowLine(
    active: Boolean,
    leftMin: Int,
    onChange: (Boolean) -> Unit,
) {
    val rule = stringResource(R.string.security_quiet_desc)
    PlainSwitch(
        stringResource(R.string.security_quiet_window),
        if (active) stringResource(R.string.security_quiet_left, leftMin.coerceAtLeast(1)) + ". " + rule else rule,
        active,
        onChange = onChange,
    )
}

/** Hiç yapmadıklarım: what no mode and no permission opens. */
@Composable
internal fun HardlineCard() =
    Column {
        MoneyText(stringResource(R.string.security_hardline_title), Modifier.padding(vertical = Space.md))
        MoneyLine(stringResource(R.string.security_hardline_b1), stringResource(R.string.rights_fixed_finance))
        MoneyLine(stringResource(R.string.security_hardline_b2), stringResource(R.string.rights_fixed_lock))
        MoneyLine(stringResource(R.string.security_hardline_b3), stringResource(R.string.rights_fixed_wipe), last = true)
        MoneyNote(stringResource(R.string.security_hardline))
    }
