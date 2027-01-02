package dev.clavent.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.mail.MailHosts
import dev.clavent.mail.MailTrouble
import dev.clavent.mail.Mailbox
import dev.clavent.mail.Mailboxes
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch

/** What the page can do. [connect] gives what went wrong, or null once the mailbox is connected. */
internal class MailActs(
    val connect: suspend (address: String, password: String, server: String) -> MailTrouble? = { _, _, _ -> null },
    val forget: (Mailbox) -> Unit = {},
    val web: (String) -> Unit = {},
)

/** Bağlantılar → E-posta (ADR-0116): the mailboxes the agent may read. */
@Composable
internal fun MailPage(app: ClaventApp) {
    val boxes by app.mail.all.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(Unit) { app.mail.load() }
    MailView(
        boxes ?: return,
        MailActs(app.mail::connect, { scope.launch { app.mail.forget(it.id) } }) { url ->
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        },
    )
}

@Composable
internal fun MailView(
    boxes: List<Mailbox>,
    acts: MailActs,
    typed: String = "",
) = Column(Modifier.fillMaxWidth()) {
    // The address the form is open for; null while it is closed.
    var form by rememberSaveable { mutableStateOf(typed.takeIf { it.isNotEmpty() }) }
    var asked by remember { mutableStateOf<Mailbox?>(null) }
    val shut = boxes.count { it.trouble == MailTrouble.SIGN_IN }
    MoneyHeadline(
        when {
            boxes.isEmpty() -> stringResource(R.string.mail_head_none)
            shut > 0 -> pluralStringResource(R.plurals.mail_head_shut, shut, shut)
            else -> pluralStringResource(R.plurals.mail_head, boxes.size, boxes.size)
        },
    )
    MoneyText(stringResource(R.string.mail_text))
    if (boxes.isNotEmpty()) {
        Column(Modifier.padding(top = Space.lg)) {
            boxes.forEachIndexed { i, box ->
                PlainState(box.address, stringResource(stateOf(box)), warn = box.trouble != null, action = stringResource(R.string.mail_change), last = i == boxes.lastIndex) { asked = box }
            }
        }
    }
    if (form != null || boxes.isEmpty()) {
        MailForm(form.orEmpty(), acts) { form = null }
    } else if (boxes.size < Mailboxes.MOST) {
        CpButton(stringResource(R.string.mail_more), { form = "" }, Modifier.fillMaxWidth().padding(top = Space.lg), primary = false)
    }
    MoneyNote(stringResource(R.string.mail_note), Modifier.padding(top = Space.md))
    asked?.let { box ->
        AskSheet(box.address, { asked = null }) {
            PlainDoor(stringResource(R.string.mail_new_password)) {
                form = box.address
                asked = null
            }
            PlainDoor(stringResource(R.string.mail_cut), stringResource(R.string.mail_cut_text), last = true) {
                acts.forget(box)
                asked = null
            }
        }
    }
}

private fun stateOf(box: Mailbox): Int =
    when (box.trouble) {
        null -> R.string.mail_open
        MailTrouble.SIGN_IN -> R.string.mail_shut
        else -> R.string.mail_silent
    }

/** Address, password and, where nobody knows it but the owner, the server. The password is kept in no saved state. */
@Composable
internal fun MailForm(
    start: String,
    acts: MailActs,
    onDone: () -> Unit,
) {
    var address by rememberSaveable(start) { mutableStateOf(start) }
    var server by rememberSaveable(start) { mutableStateOf("") }
    var password by remember(start) { mutableStateOf("") }
    var trouble by remember(start) { mutableStateOf<MailTrouble?>(null) }
    var busy by remember(start) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val whole = Regex("[^@\\s]+@[^@\\s]+\\.[^@\\s.]{2,}").matches(address.trim())
    val host = if (whole) MailHosts.of(address) else null
    Column(Modifier.fillMaxWidth().padding(top = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        ApiFormField(stringResource(R.string.mail_address), address, {
            address = it
            trouble = null
        }, keyboardType = KeyboardType.Email)
        if (host != null && host.passwords == null) {
            MoneyText(stringResource(R.string.mail_outlook))
            return@Column
        }
        if (whole && host == null) {
            ApiFormField(stringResource(R.string.mail_server), server, { server = it }, keyboardType = KeyboardType.Uri)
        }
        host?.passwords?.let { url -> PlainDoor(stringResource(R.string.mail_make, host.name), stringResource(R.string.mail_make_text), last = true) { acts.web(url) } }
        ApiFormField(stringResource(R.string.mail_password), password, {
            password = it
            trouble = null
        }, password = true, keyboardType = KeyboardType.Password)
        trouble?.let { MoneyText(stringResource(why(it))) }
        val at = host?.server ?: server.trim()
        CpButton(
            stringResource(R.string.mail_connect),
            {
                busy = true
                scope.launch {
                    trouble = acts.connect(address, password, at)
                    busy = false
                    if (trouble == null) onDone()
                }
            },
            Modifier.fillMaxWidth(),
            enabled = whole && password.isNotBlank() && at.isNotEmpty(),
            busy = busy,
        )
    }
}

private fun why(trouble: MailTrouble): Int =
    when (trouble) {
        MailTrouble.SIGN_IN -> R.string.mail_why_sign_in
        MailTrouble.ADDRESS -> R.string.mail_why_address
        MailTrouble.NETWORK -> R.string.mail_why_network
        else -> R.string.mail_why_server
    }
