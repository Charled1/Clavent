package dev.clavent.social

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dev.clavent.budget.ui.Fold
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.postWeek
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.settings.PlainLine
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Space

private const val LINE = 80
private const val OLD = 10

/** The posts of the page in the order they matter: what needs the user, what is planned, what is over. */
internal class PostShelves(
    val yours: List<Post>,
    val planned: List<Post>,
    val past: List<Post>,
)

internal fun postShelves(posts: List<Post>): PostShelves {
    val yours = setOf(PostState.ASKING, PostState.READY, PostState.FAILED, PostState.UNSURE)
    val planned = setOf(PostState.WAITING, PostState.TOLD, PostState.SENDING)
    return PostShelves(
        posts.filter { it.state in yours }.sortedBy { it.at },
        posts.filter { it.state in planned }.sortedBy { it.at },
        posts.filter { it.state == PostState.SENT || it.state == PostState.STOPPED }.sortedByDescending { it.done ?: it.at }.take(OLD),
    )
}

internal class SocialActs(
    val open: (String) -> Unit = {},
    val link: (String) -> Unit = {},
    val accounts: () -> Unit = {},
    /** The user's own subject and the places it is for. */
    val write: (String, List<Network>) -> Unit = { _, _ -> },
)

/** Sosyal medya: what waits for the user, what goes out next, a new post from the user's own subject, and the accounts. */
@Composable
fun SocialScreen(
    app: ClaventApp,
    onAccounts: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val context = LocalContext.current
    val posts by app.social.posts.collectAsState()
    val accounts by app.social.accounts.collectAsState()
    val acts =
        SocialActs(
            open = { context.startActivity(PostActivity.of(context, it)) },
            link = { url ->
                if (url.startsWith("https://")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            accounts = onAccounts,
            write = { subject, where -> onAsk(context.getString(R.string.sm_prompt, where.joinToString(", ") { it.title }, subject)) },
        )
    SocialView(posts, accounts, System.currentTimeMillis(), acts)
}

@Composable
internal fun SocialView(
    state: SocialState,
    accounts: Map<Network, AccountState>,
    now: Long,
    acts: SocialActs,
) {
    val context = LocalContext.current
    val shelves = postShelves(state.posts)
    val day = { t: Long -> DateUtils.formatDateTime(context, t, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = Space.xxl)) {
        MoneyHeadline(headline(shelves, postWeek(state.posts, now).sent))
        shelves.yours.forEachIndexed { i, p ->
            PlainDoor(p.text.lineSequence().first().take(LINE), "${p.network.title}, ${stringResource(stateText(p.state))}", last = i == shelves.yours.lastIndex) { acts.open(p.id) }
        }
        if (shelves.planned.isNotEmpty()) {
            MoneySection(stringResource(R.string.sm_planned)) {
                shelves.planned.forEachIndexed { i, p ->
                    val at = p.told?.let { maxOf(p.at, it + PostPlan.TELL_MS) } ?: p.at
                    // A wished time already past says nothing true about when it leaves.
                    val side = if (at > now) day(at) else stringResource(stateText(p.state))
                    PlainDoor(p.text.lineSequence().first().take(LINE), "${p.network.title}, $side", last = i == shelves.planned.lastIndex) { acts.open(p.id) }
                }
            }
        }
        NewPost(accounts, acts.write)
        MoneySection(stringResource(R.string.social_title)) {
            Network.entries.forEachIndexed { i, n -> PlainLine(n.title, howItStands(n, accounts[n], state.rule(n)), last = i == Network.entries.lastIndex, onClick = acts.accounts) }
        }
        if (shelves.past.isNotEmpty()) {
            Fold(stringResource(R.string.sm_past)) {
                shelves.past.forEachIndexed { i, p ->
                    val side = "${p.network.title}, ${stringResource(stateText(p.state))}, ${day(p.done ?: p.at)}"
                    PlainLine(p.text.lineSequence().first().take(LINE), side, last = i == shelves.past.lastIndex, onClick = p.link?.let { url -> { acts.link(url) } })
                }
            }
        }
        MoneyNote(stringResource(R.string.social_scope))
    }
}

@Composable
private fun headline(
    s: PostShelves,
    sent: Int,
): String =
    when {
        s.yours.isNotEmpty() -> stringResource(R.string.sm_yours, s.yours.size)
        s.planned.isNotEmpty() -> stringResource(R.string.sm_next, s.planned.size)
        sent > 0 -> stringResource(R.string.sm_sent, sent)
        else -> stringResource(R.string.sm_none)
    }

@Composable
private fun howItStands(
    n: Network,
    account: AccountState?,
    rules: PostRules,
): String =
    when {
        !SocialApps.opens(n) -> stringResource(R.string.social_only_you)
        account?.name == null -> stringResource(R.string.social_connect)
        rules.poster == Poster.AGENT -> stringResource(R.string.sm_agent_posts, rules.perDay)
        rules.poster == Poster.ME -> stringResource(R.string.sm_you_post)
        else -> stringResource(R.string.social_connected)
    }

/** The subject is always the user's: nothing is suggested here, and without one there is nothing to press. */
@Composable
private fun NewPost(
    accounts: Map<Network, AccountState>,
    onWrite: (String, List<Network>) -> Unit,
) {
    var subject by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(Network.entries.filter { accounts[it]?.name != null }.map { it.id }) }
    MoneySection(stringResource(R.string.sm_new)) {
        MoneyText(stringResource(R.string.sm_new_text))
        OutlinedTextField(
            subject,
            { subject = it },
            Modifier.fillMaxWidth().padding(top = Space.sm),
            label = { Text(stringResource(R.string.sm_subject)) },
            minLines = 2,
        )
        Row(Modifier.fillMaxWidth().padding(vertical = Space.sm).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Network.entries.forEach { n -> CpFilterChip(n.id in picked, { picked = if (n.id in picked) picked - n.id else picked + n.id }, n.title, multi = true) }
        }
        CpButton(
            stringResource(R.string.sm_write),
            {
                onWrite(subject.trim(), Network.entries.filter { it.id in picked })
                subject = ""
            },
            Modifier.fillMaxWidth(),
            enabled = subject.isNotBlank() && picked.isNotEmpty(),
        )
    }
}
