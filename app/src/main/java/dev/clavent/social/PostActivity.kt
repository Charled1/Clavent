package dev.clavent.social

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.ui.settings.PlainDoor
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space

/**
 * A finished post: who posts on this account (asked once), or the user's own tap. It never shows over the lock screen,
 * so nobody who only holds the phone can let the agent post.
 */
class PostActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        val id = intent.getStringExtra(ID)
        setContent {
            val theme by app.settings.theme.collectAsState()
            val state by app.social.posts.collectAsState()
            val accounts by app.social.accounts.collectAsState()
            val post = state.posts.firstOrNull { it.id == id }
            ClaventTheme(theme) {
                Surface(Modifier.fillMaxSize(), color = Cp.colors.bgBase, contentColor = Cp.colors.labelPrimary) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
                        CpTopBar(stringResource(R.string.social_post))
                        if (post == null) {
                            Text(stringResource(R.string.social_gone), Modifier.padding(Space.page))
                        } else {
                            PostView(
                                post,
                                connected = accounts[post.network]?.name != null,
                                PostActs(
                                    choose = { poster ->
                                        app.social.act { choose(post.network, poster) }
                                        if (poster == Poster.ME) hand(app, post) else finish()
                                    },
                                    text = { app.social.act { edit(post.id, it) } },
                                    open = { hand(app, post) },
                                    done = {
                                        app.social.act { mine(post.id) }
                                        finish()
                                    },
                                    stop = {
                                        app.social.act { stop(post.id) }
                                        finish()
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private fun hand(
        app: ClaventApp,
        post: Post,
    ) {
        runCatching { startActivity(app.social.handOver(post)) }
    }

    companion object {
        private const val ID = "post"

        fun of(
            context: Context,
            id: String,
        ): Intent = Intent(context, PostActivity::class.java).putExtra(ID, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

internal class PostActs(
    val choose: (Poster) -> Unit = {},
    val text: (String) -> Unit = {},
    val open: () -> Unit = {},
    val done: () -> Unit = {},
    val stop: () -> Unit = {},
)

@Composable
internal fun PostView(
    post: Post,
    connected: Boolean,
    acts: PostActs,
) {
    var writing by rememberSaveable { mutableStateOf(false) }
    var text by remember(post.text) { mutableStateOf(post.text) }
    val asks = post.state == PostState.ASKING
    val live = post.open || post.state == PostState.READY
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.page), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text(
            when {
                asks -> stringResource(R.string.social_who, post.network.title)
                post.state == PostState.READY -> stringResource(R.string.social_ready_title, post.network.title)
                else -> stringResource(stateText(post.state))
            },
            Modifier.padding(top = Space.md).semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        if (writing) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), supportingText = { Text("${postLength(post.network, text)} / ${post.network.most}") })
            CpButton(
                stringResource(R.string.social_keep),
                {
                    acts.text(text)
                    writing = false
                },
                Modifier.fillMaxWidth(),
                enabled = text.isNotBlank() && postLength(post.network, text) <= post.network.most,
            )
        } else {
            Surface(Modifier.fillMaxWidth(), color = Cp.colors.bgLayer2, shape = MaterialTheme.shapes.large) {
                Text(post.text, Modifier.padding(Space.lg), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (!live || writing) return@Column
        when {
            asks -> {
                CpButton(stringResource(R.string.social_agent), { acts.choose(Poster.AGENT) }, Modifier.fillMaxWidth(), enabled = connected)
                CpButton(stringResource(R.string.social_me), { acts.choose(Poster.ME) }, Modifier.fillMaxWidth(), primary = false)
                Text(stringResource(if (connected) R.string.social_once else R.string.social_connect_first), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
            post.state == PostState.READY -> {
                CpButton(stringResource(R.string.social_open, post.network.title), acts.open, Modifier.fillMaxWidth())
                CpButton(stringResource(R.string.social_did), acts.done, Modifier.fillMaxWidth(), primary = false)
            }
        }
        PlainDoor(stringResource(R.string.social_edit)) { writing = true }
        PlainDoor(stringResource(R.string.social_stop), last = true) { acts.stop() }
    }
}

internal fun stateText(state: PostState): Int =
    when (state) {
        PostState.ASKING -> R.string.social_state_asking
        PostState.WAITING -> R.string.social_state_waiting
        PostState.TOLD -> R.string.social_state_told
        PostState.SENDING -> R.string.social_state_sending
        PostState.READY -> R.string.social_state_ready
        PostState.SENT -> R.string.social_state_sent
        PostState.STOPPED -> R.string.social_state_stopped
        PostState.FAILED -> R.string.social_state_failed
        PostState.UNSURE -> R.string.social_state_unsure
    }

/** The browser's way back after a sign-in. It hands the answer on and shows the app again; it opens nothing it was sent. */
class OauthReturnActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent.dataString?.let { (application as ClaventApp).social.returned(it) }
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
