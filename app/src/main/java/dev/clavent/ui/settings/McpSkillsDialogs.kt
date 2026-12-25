package dev.clavent.ui.settings

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.FormDone
import dev.clavent.ui.FormField
import dev.clavent.ui.FormPage
import dev.clavent.ui.nav.Destination

/** The install request Clavent receives for a new skill (moved verbatim from the old /skill-yukle dialog). */
internal fun skillInstallPrompt(
    source: String,
    engineLabel: String,
    target: String,
): String =
    "Şu kaynaktan $engineLabel skill'i kur: ${source.trim()}\n" +
        "Hedef dizin: $target. GitHub deposuysa geçici klasöre git clone yap; " +
        "SKILL.md içeren klasörleri bu dizine kopyala. " +
        "Kurmadan önce SKILL.md ve varsa script'leri oku, zararlı görünen bir şey varsa kurma ve bana söyle. " +
        "Sonunda hangi skill'leri kurduğunu tek satırda yaz."

/** A source address goes to Clavent, which reads and installs the skill; the app then shows the chat. */
@Composable
internal fun SkillAddPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
    onClose: () -> Unit,
) {
    var source by remember { mutableStateOf("") }
    val target = app.chat.skillInstallPath()
    val engineLabel = stringResource(dev.clavent.settings.R.string.engine_dsh)
    FormPage(stringResource(R.string.skill_add), onClose) {
        MoneyText(stringResource(R.string.skill_hint))
        FormField(
            stringResource(R.string.skill_source),
            source,
            { source = it },
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        )
        FormDone(stringResource(R.string.skill_install), enabled = source.isNotBlank() && target != null && !app.chat.anyBusy.value) {
            app.chat.send(skillInstallPrompt(source, engineLabel, target!!))
            app.chat.reload()
            onClose()
            onNavigate(Destination.CHAT)
        }
    }
}

@Composable
internal fun ConfirmDelete(
    name: String,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        text = { Text(stringResource(R.string.mcp_skills_delete_confirm, name)) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onClose()
            }) { Text(stringResource(R.string.remove)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
