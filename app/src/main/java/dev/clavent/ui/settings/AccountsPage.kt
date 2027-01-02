package dev.clavent.ui.settings

import android.accounts.AccountManager
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.chatgpt.ChatGptState
import dev.clavent.chatgpt.PlanTrouble
import dev.clavent.social.AccountState
import dev.clavent.social.Network
import dev.clavent.social.PostActivity
import dev.clavent.social.PostRules
import dev.clavent.social.PostState
import dev.clavent.social.Poster
import dev.clavent.social.SocialApps
import dev.clavent.social.SocialState
import dev.clavent.social.SocialTrouble
import dev.clavent.social.stateText
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

internal class AccountActs(
    val signIn: (Network) -> Unit = {},
    val giveUp: (Network) -> Unit = {},
    val signOut: (Network) -> Unit = {},
    val rules: (Network, (PostRules) -> PostRules) -> Unit = { _, _ -> },
    val post: (String) -> Unit = {},
    val plan: () -> Unit = {},
    val planGiveUp: () -> Unit = {},
    val planOut: () -> Unit = {},
)

/** Hesaplar: every account with how it stands; one opened shows who posts there and within which limits. */
@Composable
internal fun AccountsPage(app: ClaventApp) {
    val context = LocalContext.current
    val accounts by app.social.accounts.collectAsState()
    val posts by app.social.posts.collectAsState()
    val plan by app.chatGpt.state.collectAsState()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { app.chatGpt.look() }
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { picked ->
            val name = picked.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
            if (name != null && activity != null) app.social.google(activity, name)
        }
    val acts =
        AccountActs(
            signIn = { n ->
                if (n == Network.YOUTUBE) {
                    // The phone shows its Google accounts; only the picked one is told to Clavent.
                    runCatching { pick.launch(AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)) }
                } else {
                    app.social.signIn(n) { context.browser(it) }
                }
            },
            giveUp = app.social::giveUp,
            signOut = app.social::signOut,
            rules = { n, edit -> app.social.act { rules(n, edit) } },
            post = { context.startActivity(PostActivity.of(context, it)) },
            plan = { app.chatGpt.signIn { context.browser(it) } },
            planGiveUp = app.chatGpt::giveUp,
            planOut = app.chatGpt::signOut,
        )
    AccountsView(accounts, posts, open?.let(Network::of), { open = it?.id }, SocialApps::opens, acts, plan)
}

/** The phone's own browser, never a page inside the app: the password is typed where the user knows it. */
private fun Context.browser(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
internal fun AccountsView(
    accounts: Map<Network, AccountState>,
    posts: SocialState,
    open: Network?,
    onOpen: (Network?) -> Unit,
    opens: (Network) -> Boolean,
    acts: AccountActs,
    plan: ChatGptState = ChatGptState(),
) = Column(Modifier.fillMaxWidth()) {
    if (open != null) {
        androidx.activity.compose.BackHandler { onOpen(null) }
        OneAccount(open, accounts[open] ?: AccountState(), posts.rule(open), opens(open), acts)
        CpButton(stringResource(R.string.social_all), { onOpen(null) }, Modifier.fillMaxWidth().padding(top = Space.lg), primary = false)
        return@Column
    }
    MoneyText(stringResource(R.string.social_intro), Modifier.padding(bottom = Space.md))
    Network.entries.forEachIndexed { i, n -> PlainDoor(n.title, doorText(opens(n), accounts[n] ?: AccountState()), last = i == Network.entries.lastIndex) { onOpen(n) } }
    PlanAccountRow(plan, acts)
    val shown = posts.posts.filter { it.open || it.state == PostState.READY || it.state == PostState.FAILED || it.state == PostState.UNSURE }
    if (shown.isNotEmpty()) {
        MoneyHeadline(stringResource(R.string.social_posts))
        shown.forEachIndexed { i, p -> PlainDoor(p.text.take(LINE), "${p.network.title}, ${stringResource(stateText(p.state))}", last = i == shown.lastIndex) { acts.post(p.id) } }
    }
}

/** A plan the user already pays for, instead of a key. What other services allow is said here too, so nobody looks for it. */
@Composable
private fun PlanAccountRow(
    plan: ChatGptState,
    acts: AccountActs,
) {
    MoneyHeadline(stringResource(R.string.chatgpt_head))
    MoneyText(plan.email?.let { stringResource(R.string.chatgpt_in, it) } ?: stringResource(R.string.chatgpt_text))
    val said =
        when (plan.trouble) {
            PlanTrouble.NETWORK -> R.string.chatgpt_network
            PlanTrouble.DENIED -> R.string.chatgpt_denied
            PlanTrouble.NO_PLAN_RIGHT -> R.string.chatgpt_no_right
            PlanTrouble.REFUSED -> R.string.chatgpt_refused
            PlanTrouble.ENDED -> R.string.chatgpt_ended
            null -> if (plan.leftOver) R.string.chatgpt_left else null
        }
    said?.let { MoneyNote(stringResource(it), Modifier.padding(top = Space.sm)) }
    val (words, act) =
        when {
            plan.signingIn -> R.string.dialog_cancel to acts.planGiveUp
            plan.email != null -> R.string.social_sign_out to acts.planOut
            else -> R.string.chatgpt_sign_in to acts.plan
        }
    CpButton(stringResource(words), act, Modifier.fillMaxWidth().padding(top = Space.md), primary = !plan.signingIn && plan.email == null)
    MoneyNote(stringResource(R.string.chatgpt_others), Modifier.padding(vertical = Space.md))
}

private const val LINE = 60

@Composable
private fun doorText(
    opens: Boolean,
    state: AccountState,
): String =
    when {
        !opens -> stringResource(R.string.social_only_you)
        state.name != null -> state.name.ifBlank { stringResource(R.string.social_connected) }
        else -> stringResource(R.string.social_connect)
    }

@Composable
private fun OneAccount(
    n: Network,
    state: AccountState,
    rules: PostRules,
    opens: Boolean,
    acts: AccountActs,
) {
    MoneyHeadline(n.title)
    if (!n.agent) {
        MoneyText(stringResource(if (n == Network.TIKTOK) R.string.social_why_tiktok else R.string.social_why_instagram))
        return
    }
    if (!opens) {
        MoneyText(if (n == Network.X) stringResource(R.string.social_not_open_x) else stringResource(R.string.social_not_open, n.title))
        MoneyNote(stringResource(R.string.social_not_open_how), Modifier.padding(top = Space.md))
        return
    }
    if (state.name == null) {
        Connect(n, state, acts)
        return
    }
    MoneyText(state.name)
    PlainSwitch(stringResource(R.string.social_agent), stringResource(R.string.social_agent_text), rules.poster == Poster.AGENT) { on ->
        acts.rules(n) { it.copy(poster = if (on) Poster.AGENT else Poster.ME) }
    }
    if (rules.poster == Poster.AGENT) {
        PlainSlider(stringResource(R.string.social_per_day), rules.perDay, 1..10) { v -> acts.rules(n) { it.copy(perDay = v) } }
        PlainSlider(stringResource(R.string.social_from), rules.from, 0..23) { v -> acts.rules(n) { it.copy(from = v) } }
        PlainSlider(stringResource(R.string.social_to), rules.to, 0..23) { v -> acts.rules(n) { it.copy(to = v) } }
        PlainSwitch(stringResource(R.string.social_tell), stringResource(R.string.social_tell_text), rules.tell, last = true) { on -> acts.rules(n) { it.copy(tell = on) } }
    }
    MoneyNote(stringResource(R.string.social_scope), Modifier.padding(vertical = Space.md))
    CpButton(stringResource(R.string.social_sign_out), { acts.signOut(n) }, Modifier.fillMaxWidth(), primary = false)
}

@Composable
private fun Connect(
    n: Network,
    state: AccountState,
    acts: AccountActs,
) {
    MoneyText(stringResource(R.string.social_will))
    PlainLine(stringResource(R.string.social_right_post), stringResource(R.string.social_right_post_text))
    PlainLine(stringResource(R.string.social_right_read), stringResource(R.string.social_right_no), last = true)
    if (n == Network.YOUTUBE) MoneyNote(stringResource(R.string.social_youtube), Modifier.padding(top = Space.md))
    state.trouble?.let { MoneyText(stringResource(troubleText(it)), Modifier.padding(top = Space.md)) }
    CpButton(stringResource(if (n == Network.YOUTUBE) R.string.social_google else R.string.social_browser), { acts.signIn(n) }, Modifier.fillMaxWidth().padding(top = Space.lg), busy = state.signingIn)
    if (state.signingIn) CpButton(stringResource(R.string.dialog_cancel), { acts.giveUp(n) }, Modifier.fillMaxWidth().padding(top = Space.sm), primary = false)
    MoneyNote(stringResource(R.string.social_browser_note), Modifier.padding(top = Space.md))
}

private fun troubleText(t: SocialTrouble): Int =
    when (t) {
        SocialTrouble.NETWORK -> R.string.social_t_network
        SocialTrouble.DENIED -> R.string.social_t_denied
        SocialTrouble.SETUP -> R.string.social_t_setup
        SocialTrouble.ENDED -> R.string.social_t_ended
        SocialTrouble.LIMIT -> R.string.social_t_limit
        SocialTrouble.REFUSED -> R.string.social_t_refused
        SocialTrouble.UNSURE -> R.string.social_state_unsure
    }
