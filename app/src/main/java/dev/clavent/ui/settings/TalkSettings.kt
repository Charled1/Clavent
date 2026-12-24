package dev.clavent.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R

private const val NAME_MAX = 40

/** One phone permission the answers use: its name, what it is for, and what Android is asked. */
private class PhoneRight(
    val title: Int,
    val desc: Int,
    val perms: List<String>,
)

// Calendar (ADR-0017), contacts (ADR-0041), SMS, call log and calendar writing (ADR-0044); tools also ask on first use.
private val PHONE_RIGHTS =
    listOf(
        PhoneRight(R.string.settings_calendar, R.string.settings_calendar_desc, listOf(Manifest.permission.READ_CALENDAR)),
        PhoneRight(
            R.string.settings_calendar_write,
            R.string.settings_calendar_write_desc,
            listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR),
        ),
        PhoneRight(R.string.settings_contacts, R.string.settings_contacts_desc, listOf(Manifest.permission.READ_CONTACTS)),
        PhoneRight(R.string.settings_sms, R.string.settings_sms_desc, listOf(Manifest.permission.READ_SMS)),
        PhoneRight(R.string.settings_call_log, R.string.settings_call_log_desc, listOf(Manifest.permission.READ_CALL_LOG)),
    )

/** Takvim, kişiler, mesajlar: what of the phone's own data the helper may look at for its answers. */
@Composable
internal fun PhoneRightsPart() =
    Column {
        PHONE_RIGHTS.forEachIndexed { i, right -> PermissionLine(right, i == PHONE_RIGHTS.lastIndex) }
    }

/** What the user is called; the name is the word that changes it. */
@Composable
internal fun nameSaid(
    name: String,
    onEdit: () -> Unit,
): Said =
    if (name.isBlank()) {
        said(stringResource(R.string.talk_unnamed), stringResource(R.string.talk_word_unnamed), onEdit)
    } else {
        said(stringResource(R.string.talk_named), name, onEdit)
    }

@Composable
internal fun NameDialog(
    name: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_user_name)) },
        text = {
            OutlinedTextField(
                draft,
                { draft = it.take(NAME_MAX) },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.settings_user_name_hint)) },
            )
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text(stringResource(R.string.dialog_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** A switch that asks Android for the permission when turned on and opens the app's settings (to revoke) when turned off. */
@Composable
private fun PermissionLine(
    right: PhoneRight,
    last: Boolean,
) {
    val context = LocalContext.current

    fun granted(): Boolean = right.perms.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var on by remember { mutableStateOf(granted()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { on = granted() }
    PlainSwitch(stringResource(right.title), stringResource(right.desc), on, last = last) { want ->
        if (want) {
            ask.launch(right.perms.toTypedArray())
        } else {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }
    }
}

/** How the bubble stands. */
internal enum class BubbleStand { SHOWN, HIDDEN, NEEDS_LEAVE }

internal fun bubbleStand(
    enabled: Boolean,
    canShow: Boolean,
): BubbleStand =
    when {
        !enabled -> BubbleStand.HIDDEN
        canShow -> BubbleStand.SHOWN
        else -> BubbleStand.NEEDS_LEAVE
    }

/** Shows or hides the bubble; when the phone has not allowed it yet, its page for that opens. */
internal fun showBubble(
    app: ClaventApp,
    context: Context,
    want: Boolean,
): BubbleStand {
    if (want && !app.bubble.canShow()) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
    }
    app.bubble.setEnabled(want)
    return bubbleStand(want, app.bubble.canShow())
}

/** Whether the bubble is there, as one sentence. */
@Composable
internal fun bubbleSaid(
    stand: BubbleStand,
    onWord: () -> Unit,
): Said {
    val (text, word) =
        when (stand) {
            BubbleStand.SHOWN -> R.string.talk_bubble to R.string.talk_word_bubble_on
            BubbleStand.HIDDEN -> R.string.talk_bubble to R.string.talk_word_bubble_off
            BubbleStand.NEEDS_LEAVE -> R.string.talk_bubble_leave to R.string.talk_word_bubble_leave
        }
    return said(stringResource(text), stringResource(word), onWord)
}
