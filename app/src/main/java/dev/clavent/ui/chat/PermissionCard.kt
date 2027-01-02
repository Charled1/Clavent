package dev.clavent.ui.chat

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

/** The permission the last question still waits for. Read from the conversation itself, so a restart does not lose it. */
internal fun waitingPermission(items: List<ChatItem>): String? {
    val turn = items.subList(items.indexOfLast { it is ChatItem.User } + 1, items.size)
    val last = turn.indexOfLast { it is ChatItem.Tool && it.result != null && PermissionGate.cardOf(it.result.orEmpty()) != null }
    val perm = ((turn.getOrNull(last) as? ChatItem.Tool)?.result)?.let(PermissionGate::cardOf) ?: return null
    val tool = (turn[last] as ChatItem.Tool).name
    return perm.takeIf { turn.drop(last + 1).none { it is ChatItem.Tool && it.name == tool && it.result != null } }
}

/** True once the question went on: a second answer stands after the one that said it could not see. */
internal fun wentOn(items: List<ChatItem>): Boolean {
    val at = items.indexOfLast { it is ChatItem.Tool && PermissionGate.cardOf(it.result.orEmpty()) != null }
    return items.drop(at + 1).count { it is ChatItem.Assistant } > 1
}

/** The card under the answer that could not go on: Android's own question on the spot, then the same question goes on by itself. */
@Composable
internal fun WaitingPermission(
    app: ClaventApp,
    items: List<ChatItem>,
    onFill: (String) -> Unit,
) {
    val busy by app.chat.busy.collectAsState()
    val perm = remember(items) { waitingPermission(items) }
    if (perm == null || busy) return
    val ctx = LocalContext.current
    val declines = remember { PermissionDeclines.of(app) }

    fun given() = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    var has by remember(perm) { mutableStateOf(given()) }
    var blocked by rememberSaveable(perm) { mutableStateOf(false) }
    var gone by remember(perm) { mutableStateOf(!blocked && declines.declinedToday(listOf(perm))) }

    fun goOn() {
        declines.clear(listOf(perm))
        app.chat.goOn(PERMISSION_GIVEN)
    }

    fun no() {
        declines.decline(listOf(perm))
        gone = true
    }
    // Given on the app's page meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { has = given() }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { yes ->
            has = yes
            when {
                yes -> goOn()
                // Android shows its question no more: only its own page can change that.
                ctx.findActivity()?.let { ActivityCompat.shouldShowRequestPermissionRationale(it, perm) } == false -> {
                    declines.decline(listOf(perm))
                    blocked = true
                }
                else -> no()
            }
        }
    if (gone || (has && wentOn(items))) return
    val line = stringResource(R.string.perm_card_myself_line)
    PermissionCard(
        when {
            has -> PermissionStep.READY
            blocked -> PermissionStep.BLOCKED
            else -> PermissionStep.ASK
        },
        onYes = {
            when {
                has -> goOn()
                blocked ->
                    runCatching {
                        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
                    }
                else -> ask.launch(perm)
            }
        },
        onMyself = {
            no()
            onFill(line)
        },
        onNo = ::no,
    )
}

@Composable
internal fun PermissionCard(
    step: PermissionStep,
    onYes: () -> Unit,
    onMyself: () -> Unit,
    onNo: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.sm).clip(Radius.panel).panelFill().panelLine(Radius.panel)
            .padding(horizontal = Space.page, vertical = Space.lg).semantics { liveRegion = LiveRegionMode.Polite }.testTag("permission-card"),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            stringResource(if (step == PermissionStep.READY) R.string.perm_card_ready else R.string.perm_card_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            color = Cp.colors.labelPrimary,
        )
        if (step != PermissionStep.READY) {
            Text(
                stringResource(if (step == PermissionStep.BLOCKED) R.string.perm_card_blocked else R.string.perm_card_text),
                style = MaterialTheme.typography.bodyLarge,
                color = Cp.colors.labelSecondary,
            )
        }
        CpButton(
            stringResource(
                when (step) {
                    PermissionStep.ASK -> R.string.perm_card_allow
                    PermissionStep.BLOCKED -> R.string.perm_card_open
                    PermissionStep.READY -> R.string.perm_card_go_on
                },
            ),
            onYes,
            Modifier.fillMaxWidth(),
        )
        if (step != PermissionStep.READY) {
            Column {
                WorkGo(stringResource(R.string.perm_card_myself), "permission-myself", onMyself)
                WorkGo(stringResource(R.string.perm_card_no), "permission-no", onNo)
            }
        }
    }
}
