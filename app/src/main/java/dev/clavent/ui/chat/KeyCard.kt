package dev.clavent.ui.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.futures.FuturesEnv
import dev.clavent.keys.BINANCE
import dev.clavent.keys.BINANCE_DEMO
import dev.clavent.keys.KeyTrouble
import dev.clavent.keys.MAIL
import dev.clavent.keys.OF_MODEL
import dev.clavent.tools.comms.PermissionDeclines
import dev.clavent.tools.keys.KeyGate
import dev.clavent.tools.keys.KeyPlace
import dev.clavent.ui.FormField
import dev.clavent.ui.futures.apiManagementUrl
import dev.clavent.ui.settings.MailActs
import dev.clavent.ui.settings.MailForm
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine
import kotlinx.coroutines.launch

/** The word the app gives the model once the key is in the vault. The key is not in it. */
internal const val KEY_GIVEN =
    "The user has just put the key you were waiting for into the vault; it was accepted. Go on with what they asked for, and call the tool that needed it again. Do not ask for the key again."

/** What the last question still waits for. Read from the conversation itself, so a restart does not lose it. */
internal fun waitingKey(items: List<ChatItem>): KeyGate.Ask? {
    val turn = items.subList(items.indexOfLast { it is ChatItem.User } + 1, items.size)
    val at = turn.indexOfLast { keyAsked(it) != null }
    // A second answer stands after the one that said what was missing: the work went on.
    return turn.getOrNull(at)?.let(::keyAsked)?.takeIf { turn.drop(at + 1).count { it is ChatItem.Assistant && !it.interim } < 2 }
}

private fun keyAsked(item: ChatItem): KeyGate.Ask? = (item as? ChatItem.Tool)?.result?.let(KeyGate::cardOf)

/** ADR-0155: what the card shows about the place a key is for. */
internal data class KeyCardUi(
    val place: String,
    val name: String,
    /** Where the key is sent, for a service whose address the user may not know. */
    val host: String? = null,
    /** The page where such a key is made. */
    val page: String? = null,
) {
    val twoParts get() = place == BINANCE || place == BINANCE_DEMO
}

private val KEY_PAGES =
    mapOf(
        BINANCE to apiManagementUrl(FuturesEnv.REAL),
        BINANCE_DEMO to apiManagementUrl(FuturesEnv.DEMO),
        OF_MODEL + "openai" to "https://platform.openai.com/api-keys",
        OF_MODEL + "anthropic" to "https://console.anthropic.com/settings/keys",
        OF_MODEL + "deepseek-api" to "https://platform.deepseek.com/api_keys",
    )

/** The card under the answer that lacks a key: it goes from here to the vault, and the same work goes on. */
@Composable
internal fun WaitingKey(
    app: ClaventApp,
    ask: KeyGate.Ask,
    items: List<ChatItem>,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val declines = remember { PermissionDeclines.of(app) }
    val asked = remember(items) { items.indexOfLast { keyAsked(it) != null } }
    var round by remember(ask, asked) { mutableStateOf(0) }
    var place by remember(ask, asked) { mutableStateOf<KeyPlace?>(null) }
    var gone by remember(ask, asked) { mutableStateOf(false) }
    LaunchedEffect(ask, asked, round) { place = app.keys.place(ask.place) }
    // Given on its own page meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { round++ }
    val at = place ?: return
    if (gone) return

    fun goOn() {
        declines.clear(KeyGate.declineKey(at.id))
        gone = true
        app.chat.goOn(KEY_GIVEN)
    }

    fun no() {
        declines.decline(KeyGate.declineKey(at.id))
        gone = true
    }
    when {
        at.has && !ask.again -> KeyReady(at.name, ::goOn)
        at.id == MAIL -> {
            val acts =
                MailActs(connect = { address, password, server ->
                    app.mail.connect(address, password, server).also { if (it == null) goOn() }
                }, web = { openPage(context, it) })
            MailKeyCard(acts, ::no)
        }
        else ->
            KeyCard(
                remember(at.id) { KeyCardUi(at.id, at.name, app.keys.host(at.id), KEY_PAGES[at.id]) },
                keep = { key, secret -> app.keys.keep(at.id, key, secret) },
                onKept = { scope.launch { goOn() } },
                onPage = { openPage(context, it) },
                onNo = ::no,
            )
    }
}

private fun openPage(
    context: Context,
    url: String,
) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** What is typed here is in no saved state: it is gone when the card is left. */
@Composable
internal fun KeyCard(
    ui: KeyCardUi,
    keep: suspend (key: String, secret: String) -> KeyTrouble?,
    onKept: () -> Unit,
    onPage: (String) -> Unit,
    onNo: () -> Unit,
    start: KeyTrouble? = null,
) {
    val scope = rememberCoroutineScope()
    var key by remember(ui.place) { mutableStateOf("") }
    var secret by remember(ui.place) { mutableStateOf("") }
    var busy by remember(ui.place) { mutableStateOf(false) }
    var trouble by remember(ui.place) { mutableStateOf(start) }

    fun save() {
        busy = true
        scope.launch {
            val no = keep(key, secret)
            // Kept or not, it does not stay on the screen.
            key = ""
            secret = ""
            busy = false
            trouble = no
            if (no == null) onKept()
        }
    }
    KeyPanel {
        val no = trouble
        KeyTitle(stringResource(no?.title ?: R.string.key_card_title, ui.name))
        if (no != null) {
            KeyText(stringResource(no.text))
            if (no.atBinance && ui.page != null) CpButton(stringResource(R.string.key_card_fix), { onPage(ui.page) }, Modifier.fillMaxWidth())
            CpButton(stringResource(R.string.key_card_again), { trouble = null }, Modifier.fillMaxWidth(), primary = !(no.atBinance && ui.page != null))
        } else {
            FormField(stringResource(R.string.key_card_key), key, { key = it }, secret = true)
            if (ui.twoParts) {
                FormField(stringResource(R.string.key_card_secret), secret, { secret = it }, secret = true)
                KeyText(stringResource(R.string.key_card_binance_rules))
            }
            CpButton(
                stringResource(R.string.key_card_save),
                ::save,
                Modifier.fillMaxWidth(),
                enabled = key.isNotBlank() && (!ui.twoParts || secret.isNotBlank()),
                busy = busy,
            )
        }
        Column {
            if (no == null && ui.page != null) WorkGo(stringResource(R.string.key_card_where), "key-where") { onPage(ui.page) }
            WorkGo(stringResource(R.string.key_card_cancel), "key-no", onNo)
        }
        KeyNote(ui.host?.let { stringResource(R.string.key_card_note_host, it) } ?: stringResource(R.string.key_card_note))
    }
}

/** The mailbox's own form, which already tries the password before it keeps it. */
@Composable
internal fun MailKeyCard(
    acts: MailActs,
    onNo: () -> Unit,
) = KeyPanel {
    KeyTitle(stringResource(R.string.key_card_mail_title))
    MailForm("", acts) {}
    WorkGo(stringResource(R.string.key_card_cancel), "key-no", onNo)
    KeyNote(stringResource(R.string.key_card_note))
}

/** The key was given elsewhere; nothing starts by itself. */
@Composable
internal fun KeyReady(
    name: String,
    onGo: () -> Unit,
) = KeyPanel {
    KeyTitle(stringResource(R.string.key_card_done, name))
    CpButton(stringResource(R.string.perm_card_go_on), onGo, Modifier.fillMaxWidth())
}

/** What is left of the card: one line, as long as the key is there. */
@Composable
internal fun KeyReceipt(
    app: ClaventApp,
    id: String,
) {
    val place by produceState<KeyPlace?>(null, id) { value = app.keys.place(id) }
    place?.takeIf { it.has }?.let { KeyReceiptView(it.name, id == BINANCE || id == BINANCE_DEMO) }
}

@Composable
internal fun KeyReceiptView(
    name: String,
    binance: Boolean,
) = Column(
    Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.lg).background(Cp.colors.bgLayer2).padding(Space.lg).testTag("key-receipt"),
    verticalArrangement = Arrangement.spacedBy(Space.xs),
) {
    Text(stringResource(R.string.key_card_done, name), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
    if (binance) Text(stringResource(R.string.key_card_done_binance), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
}

@Composable
private fun KeyPanel(content: @Composable () -> Unit) =
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.panel).panelFill().panelLine(Radius.panel)
            .padding(horizontal = Space.page, vertical = Space.lg).semantics { liveRegion = LiveRegionMode.Polite }.testTag("key-card"),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) { content() }

@Composable
private fun KeyTitle(text: String) = Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = Cp.colors.labelPrimary)

@Composable
private fun KeyText(text: String) = Text(text, style = MaterialTheme.typography.bodyLarge, color = Cp.colors.labelSecondary)

@Composable
private fun KeyNote(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelTertiary)
