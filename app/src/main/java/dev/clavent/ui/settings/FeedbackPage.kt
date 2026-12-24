package dev.clavent.ui.settings

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyText
import dev.clavent.diag.DiagLog
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Feedback (About): builds the diagnostics text (app version and build, Android version,
 * device model, engine status, the last 50 redacted [DiagLog] lines — see [buildFeedbackText]), shows
 * it in a preview dialog, and only then sends it through the share sheet (ACTION_SEND). A mail app
 * finds the project's address filled in; the user still chooses where it goes. The log read runs off the main thread.
 */
@Composable
fun FeedbackPage(app: ClaventApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engineAlive by app.dshEngine.alive.collectAsState()
    var preparing by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }

    val androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"
    val engineStatus = stringResource(if (engineAlive) R.string.diag_active else R.string.settings_status_off)

    fun prepare() {
        if (preparing) return
        preparing = true
        scope.launch {
            val text =
                withContext(Dispatchers.IO) {
                    buildFeedbackText(
                        FeedbackInput(
                            appVersion = BuildConfig.VERSION_NAME,
                            buildCode = BuildConfig.VERSION_CODE,
                            androidVersion = androidVersion,
                            deviceModel = deviceModel,
                            engineStatus = engineStatus,
                            diagLog = DiagLog.read(),
                        ),
                        FeedbackLabels(
                            app = context.getString(R.string.feedback_label_app),
                            build = context.getString(R.string.feedback_label_build),
                            android = context.getString(R.string.feedback_label_android),
                            device = context.getString(R.string.feedback_label_device),
                            engine = context.getString(R.string.feedback_label_engine),
                            log = context.getString(R.string.feedback_label_log),
                        ),
                    )
                }
            preparing = false
            preview = text
        }
    }

    FeedbackContent(
        facts =
            listOf(
                stringResource(R.string.feedback_label_app) to
                    stringResource(R.string.about_build, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                stringResource(R.string.feedback_label_android) to androidVersion,
                stringResource(R.string.feedback_label_device) to deviceModel,
                stringResource(R.string.feedback_label_engine) to engineStatus,
            ),
        preparing = preparing,
        onPrepare = ::prepare,
    )
    preview?.let { text ->
        FeedbackPreviewDialog(
            text = text,
            onDismiss = { preview = null },
            onSend = {
                val send =
                    Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_EMAIL, arrayOf(CONTACT_MAIL))
                        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.feedback_subject, BuildConfig.VERSION_NAME))
                        .putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, null)) }
                preview = null
            },
        )
    }
}

/** The project's public address (user 2026-12-24). */
internal const val CONTACT_MAIL = "claventofficial@gmail.com"

/** What the text will hold, with its real values, and the button that prepares it. */
@Composable
internal fun FeedbackContent(
    /** Name and value of every line of the text's head, as they stand now. */
    facts: List<Pair<String, String>>,
    preparing: Boolean,
    onPrepare: () -> Unit,
) {
    Column {
        MoneyHeadline(stringResource(R.string.fb_said))
        MoneyText(stringResource(R.string.feedback_body))
        PlainSection(stringResource(R.string.fb_holds)) {
            facts.forEach { (name, value) -> MoneyLine(name, value) }
            MoneyLine(stringResource(R.string.feedback_label_log), stringResource(R.string.fb_log), last = true)
        }
        CpButton(
            stringResource(R.string.feedback_prepare),
            onClick = onPrepare,
            modifier = Modifier.fillMaxWidth().padding(top = Space.lg),
            busy = preparing,
        )
    }
}

/** The preview the user reads before anything is sent; sending uses the system share sheet. */
@Composable
internal fun FeedbackPreviewDialog(
    text: String,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.feedback_preview_title)) },
        text = {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = onSend) { Text(stringResource(R.string.feedback_send)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}
