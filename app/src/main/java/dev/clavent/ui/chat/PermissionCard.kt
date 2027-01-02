package dev.clavent.ui.chat

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.tools.comms.PermissionDeclines
import dev.clavent.tools.comms.PermissionGate
import dev.clavent.ui.findActivity
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.panelFill
import dev.clavent.ui.theme.panelLine

/** The word the app gives the model once the permission is there. */
internal const val PERMISSION_GIVEN =
    "The user has just given the permission the last question was waiting for. Call the same tool again now and answer that question. Do not ask for the permission again."

internal enum class PermissionStep { ASK, BLOCKED, READY }

internal class PermissionWords(
    @param:StringRes val title: Int,
    @param:StringRes val ready: Int,
    @param:StringRes val allow: Int,
    @param:StringRes val blocked: Int,
    @param:StringRes val text: Int = R.string.perm_card_work,
    /** For what is turned on in Android's settings: [blocked] is then what to look for when it is still off. */
    val page: Boolean = false,
)

private fun wordsOf(kind: String): PermissionWords =
    when (kind) {
        "calendar_write" -> PermissionWords(R.string.perm_calendar_write_title, R.string.perm_calendar_write_ready, R.string.perm_calendar_write_allow, R.string.perm_calendar_write_blocked)
        "sms" -> PermissionWords(R.string.perm_sms_title, R.string.perm_sms_ready, R.string.perm_sms_allow, R.string.perm_sms_blocked)
        "calls" -> PermissionWords(R.string.perm_calls_title, R.string.perm_calls_ready, R.string.perm_calls_allow, R.string.perm_calls_blocked)
        "contacts" -> PermissionWords(R.string.perm_contacts_title, R.string.perm_contacts_ready, R.string.perm_contacts_allow, R.string.perm_contacts_blocked)
        "files" -> PermissionWords(R.string.perm_files_title, R.string.perm_files_ready, R.string.perm_files_allow, R.string.perm_files_blocked)
        "notifications" ->
            PermissionWords(R.string.perm_notifs_title, R.string.perm_notifs_ready, R.string.perm_page_open, R.string.perm_page_still, R.string.perm_notifs_text, page = true)
        "screen" -> PermissionWords(R.string.perm_screen_title, R.string.perm_screen_ready, R.string.perm_page_open, R.string.perm_page_still, R.string.perm_screen_text, page = true)
        "usage" -> PermissionWords(R.string.perm_usage_title, R.string.perm_usage_ready, R.string.perm_page_open, R.string.perm_page_still, R.string.perm_usage_text, page = true)
        else -> PermissionWords(R.string.perm_card_title, R.string.perm_card_ready, R.string.perm_card_allow, R.string.perm_card_blocked, R.string.perm_card_text)
    }

/** The card the last question still waits for. Read from the conversation itself, so a restart does not lose it. */
internal fun waitingPermission(items: List<ChatItem>): String? {
    val turn = items.subList(items.indexOfLast { it is ChatItem.User } + 1, items.size)
    val last = turn.indexOfLast { it is ChatItem.Tool && it.result != null && PermissionGate.cardOf(it.result.orEmpty()) != null }
    val kind = ((turn.getOrNull(last) as? ChatItem.Tool)?.result)?.let(PermissionGate::cardOf) ?: return null
    val tool = (turn[last] as ChatItem.Tool).name
    return kind.takeIf { turn.drop(last + 1).none { it is ChatItem.Tool && it.name == tool && it.result != null } }
}

/** True once the question went on: a second answer stands after the one that said it could not see. */
internal fun wentOn(items: List<ChatItem>): Boolean {
    val at = items.indexOfLast { it is ChatItem.Tool && PermissionGate.cardOf(it.result.orEmpty()) != null }
    return items.drop(at + 1).count { it is ChatItem.Assistant } > 1
}

/**
 * The way to a settings page and back. The chat holds it, not the card: back from Android the card may be scrolled away, and
 * the yes must still be heard.
 */
internal class PermissionTrip(
    private val sent: MutableState<String?>,
    private val off: MutableState<String?>,
) {
    fun left(kind: String) {
        sent.value = kind
    }

    /** Came back from there and it was still off. */
    fun stillOff(kind: String) = off.value == kind

    /** The kind whose page was open until now; null when nothing was. */
    fun back(given: (String) -> Boolean): String? {
        val kind = sent.value ?: return null
        sent.value = null
        off.value = kind.takeUnless(given)
        return kind
    }
}

@Composable
internal fun rememberPermissionTrip(
    app: ClaventApp,
    items: List<ChatItem>,
    onBack: () -> Unit,
): PermissionTrip {
    val ctx = LocalContext.current
    val sent = rememberSaveable { mutableStateOf<String?>(null) }
    val off = rememberSaveable { mutableStateOf<String?>(null) }
    val trip = remember { PermissionTrip(sent, off) }
    val now by rememberUpdatedState(items)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        trip.back { PermissionGate.given(ctx, it) }?.let { kind ->
            onBack()
            if (!trip.stillOff(kind) && waitingPermission(now) == kind) {
                PermissionDeclines.of(app).clear(PermissionGate.permissions(kind))
                app.chat.goOn(PERMISSION_GIVEN)
            }
        }
    }
    return trip
}

/** The card under the answer that could not go on: Android's own question on the spot, then the same question goes on by itself. */
@Composable
internal fun WaitingPermission(
    app: ClaventApp,
    items: List<ChatItem>,
    trip: PermissionTrip,
    onFill: (String) -> Unit,
) {
    val busy by app.chat.busy.collectAsState()
    val kind = remember(items) { waitingPermission(items) }
    if (kind == null || busy) return
    val perms = PermissionGate.permissions(kind)
    val page = PermissionGate.pageOf(kind)
    val ctx = LocalContext.current
    val declines = remember { PermissionDeclines.of(app) }

    fun given() = PermissionGate.given(ctx, kind)

    var has by remember(kind) { mutableStateOf(given()) }
    var blocked by rememberSaveable(kind) { mutableStateOf(false) }
    var gone by remember(kind) { mutableStateOf(!blocked && declines.declinedToday(perms)) }

    fun goOn() {
        declines.clear(perms)
        app.chat.goOn(PERMISSION_GIVEN)
    }

    fun no() {
        declines.decline(perms)
        gone = true
    }
    // Given on the app's page meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { has = given() }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
            val yes = answers.isNotEmpty() && answers.values.all { it }
            has = yes
            when {
                yes -> goOn()
                // Android shows its question no more: only its own page can change that.
                ctx.findActivity()?.let { a -> perms.none { ActivityCompat.shouldShowRequestPermissionRationale(a, it) } } == true -> {
                    declines.decline(perms)
                    blocked = true
                }
                else -> no()
            }
        }
    if (gone || (has && wentOn(items))) return
    val line = stringResource(R.string.perm_card_myself_line)
    PermissionCard(
        kind,
        when {
            has -> PermissionStep.READY
            blocked || trip.stillOff(kind) -> PermissionStep.BLOCKED
            else -> PermissionStep.ASK
        },
        onYes = {
            when {
                has -> goOn()
                page != null -> if (openPage(ctx, page)) trip.left(kind)
                blocked -> openAppPage(ctx)
                else -> ask.launch(perms.toTypedArray())
            }
        },
        onMyself = {
            no()
            onFill(line)
        },
        onNo = ::no,
        onApp = { openAppPage(ctx) },
    )
}

/** The home page's own question for the calendar, where no question of the user waits for it; null once it is open. */
@Composable
internal fun rememberCalendarAsk(): (() -> Unit)? {
    val ctx = LocalContext.current
    val perms = PermissionGate.permissions("calendar")

    fun given() = perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    var has by remember { mutableStateOf(given()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { has = given() }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            has = given()
            // Android shows its question no more: only its own page can change that.
            if (!has && ctx.findActivity()?.let { a -> perms.none { ActivityCompat.shouldShowRequestPermissionRationale(a, it) } } == true) openAppPage(ctx)
        }
    return if (has) null else ({ ask.launch(perms.toTypedArray()) })
}

private fun openAppPage(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))) }
}

/** Android's own page for it; the app's page on a phone that lacks that one. */
private fun openPage(
    ctx: Context,
    page: String,
): Boolean = runCatching { ctx.startActivity(Intent(page)) }.onFailure { openAppPage(ctx) }.isSuccess

@Composable
internal fun PermissionCard(
    kind: String,
    step: PermissionStep,
    onYes: () -> Unit,
    onMyself: () -> Unit,
    onNo: () -> Unit,
    onApp: () -> Unit = {},
) {
    val words = wordsOf(kind)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.panel).panelFill().panelLine(Radius.panel)
            .padding(horizontal = Space.page, vertical = Space.lg).semantics { liveRegion = LiveRegionMode.Polite }.testTag("permission-card"),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            stringResource(if (step == PermissionStep.READY) words.ready else words.title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = Cp.colors.labelPrimary,
        )
        if (step != PermissionStep.READY) {
            Text(
                stringResource(if (step == PermissionStep.BLOCKED) words.blocked else words.text),
                style = MaterialTheme.typography.bodyLarge,
                color = Cp.colors.labelSecondary,
            )
        }
        CpButton(
            stringResource(
                when (step) {
                    PermissionStep.ASK -> words.allow
                    PermissionStep.BLOCKED -> if (words.page) words.allow else R.string.perm_card_open
                    PermissionStep.READY -> R.string.perm_card_go_on
                },
            ),
            onYes,
            Modifier.fillMaxWidth(),
        )
        if (step != PermissionStep.READY) {
            Column {
                // Hours can be said in a sentence; messages and files cannot.
                if (kind == "calendar") WorkGo(stringResource(R.string.perm_card_myself), "permission-myself", onMyself)
                if (words.page && step == PermissionStep.BLOCKED) WorkGo(stringResource(R.string.perm_card_open), "permission-app", onApp)
                WorkGo(stringResource(R.string.perm_card_no), "permission-no", onNo)
            }
        }
    }
}
