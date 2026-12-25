package dev.clavent.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.clavent.R

/** What a one-word question asks: [hint] stands in the box, [note] above it, [done] is the button. */
class SayAsk(
    val title: String,
    val hint: String,
    val done: String,
    val text: String = "",
    val note: String? = null,
    val most: Int = 200,
    val keyboard: KeyboardOptions = KeyboardOptions.Default,
)

/**
 * Asks for one short thing. [ready] says whether what is written may be sent; [onDone] answers null when it was taken,
 * or the sentence that says why not, and the question stays open.
 */
@Composable
fun SayDialog(
    ask: SayAsk,
    onDismiss: () -> Unit,
    ready: (String) -> Boolean = { it.isNotBlank() },
    onDone: (String) -> String?,
) {
    var text by rememberSaveable { mutableStateOf(ask.text) }
    var wrong by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ask.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                ask.note?.let { Text(it) }
                SayField(
                    text,
                    {
                        text = it.take(ask.most)
                        wrong = null
                    },
                    ask.hint,
                    most = 1,
                    keyboard = ask.keyboard,
                )
                wrong?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Cp.colors.error) }
            }
        },
        confirmButton = { TextButton(onClick = { wrong = onDone(text) }, enabled = ready(text)) { Text(ask.done) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
