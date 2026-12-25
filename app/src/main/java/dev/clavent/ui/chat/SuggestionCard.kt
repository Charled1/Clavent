package dev.clavent.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.assistant.ClaventSuggestions
import dev.clavent.assistant.Suggestion
import dev.clavent.assistant.SuggestionKind
import dev.clavent.assistant.SuggestionRules
import dev.clavent.assistant.actionRes
import dev.clavent.assistant.promptRes
import dev.clavent.assistant.textRes
import dev.clavent.mcp.untrusted
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.theme.CpIcons

/** What a card shows and sends, resolved from string resources for rule suggestions. */
internal class CardContent(val icon: ImageVector, val text: String, val action: String, val prompt: String)

@Composable
internal fun content(s: Suggestion): CardContent =
    when (s) {
        // Haiku wrote this prompt from notifications: it goes inside <untrusted>, after the card text and a framing line.
        is Suggestion.Claude ->
            CardContent(
                CpIcons.Notebook,
                s.text,
                s.action,
                ClaventSuggestions.chatMessage(s, stringResource(R.string.sugg_claude_prefix)),
            )
        is Suggestion.Rule -> {
            val ctx = LocalContext.current
            val subject = s.subject.orEmpty()
            val icon =
                when (s.kind) {
                    SuggestionKind.BILL, SuggestionKind.MISSED_CALL -> CpIcons.Bell
                    SuggestionKind.MORNING, SuggestionKind.FIRST_AUTOMATION -> CpIcons.Clock
                    else -> CpIcons.Notebook
                }
            // Notification text is someone else's words: shown as is, but sent to Claude only inside <untrusted>.
            // The messages card names an app (its label), which is ours to show and send.
            // A finance app's bill after a restart: only the app is known, and its label is ours to show and send.
            val bank = s.id.startsWith(SuggestionRules.BANK_PREFIX)
            val shown =
                if (s.kind == SuggestionKind.MESSAGES || bank) {
                    remember(subject) {
                        InstalledApps(ctx).label(subject) ?: subject
                    }
                } else {
                    subject
                }
            val sent =
                if (s.kind == SuggestionKind.BILL || s.kind == SuggestionKind.MISSED_CALL) {
                    untrusted(
                        "notifications",
                        subject,
                    )
                } else {
                    shown
                }
            val prompt = if (bank) stringResource(R.string.sugg_bill_bank_prompt, shown) else stringResource(s.kind.promptRes(), sent)
            CardContent(icon, stringResource(s.kind.textRes(), shown), stringResource(s.kind.actionRes()), prompt)
        }
    }
