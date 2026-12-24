package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.nav.Destination

/**
 * Settings → Privacy (About): what stays on the phone, what leaves it and when, and what is never
 * logged, built from the threat model. Where a live setting changes the answer (screen memory, the
 * screen-look preview, the model route, the remote capability providers) the page shows its current
 * value and the line opens that setting.
 */
@Composable
fun PrivacyPage(
    app: ClaventApp,
    onNavigate: (Destination) -> Unit,
) {
    val screenMemoryOn by app.settings.memoryEnabled.collectAsState()
    val screenLookPreviewOn by app.settings.screenLookShowPreview.collectAsState()
    val modelProvider by app.settings.dshProvider.collectAsState()
    val modelModel by app.settings.dshModel.collectAsState()
    val picks by app.settings.capabilityPicks.collectAsState()
    val status =
        remember(screenMemoryOn, screenLookPreviewOn, modelProvider, modelModel, picks) {
            privacyStatus(
                PrivacySnapshot(
                    screenMemoryOn = screenMemoryOn,
                    screenLookPreviewOn = screenLookPreviewOn,
                    modelProvider = modelProvider,
                    modelModel = modelModel,
                    picks = picks,
                ),
            )
        }
    val openPage = LocalOpenSettingsPage.current
    PrivacyContent(
        status = status,
        onOpenMemory = { onNavigate(Destination.MEMORY) },
        onOpenModels = { openPage(SettingsPage.MODELS) },
        onOpenAppearance = { openPage(SettingsPage.APPEARANCE) },
    )
}

/** Where words go now, then what stays, what leaves and what is never written down. */
@Composable
internal fun PrivacyContent(
    status: PrivacyStatus,
    onOpenMemory: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenAppearance: () -> Unit,
) {
    val phone = stringResource(R.string.priv_phone_words)
    Column {
        PageSaid(
            listOf(
                if (status.modelRoute.isBlank()) {
                    said(stringResource(R.string.priv_said_none), stringResource(R.string.priv_word_none), onOpenModels)
                } else {
                    said(stringResource(R.string.priv_said), status.modelRoute, onOpenModels)
                },
            ),
        )
        PlainSection(stringResource(R.string.privacy_on_device_title), stringResource(R.string.privacy_on_device_body)) {
            PlainDoor(stringResource(R.string.privacy_row_screen_memory), onOff(status.screenMemoryOn), last = true, onClick = onOpenMemory)
        }
        PlainSection(stringResource(R.string.privacy_leaves_title), stringResource(R.string.privacy_leaves_body)) {
            PlainDoor(stringResource(R.string.privacy_row_screen_preview), onOff(status.screenLookPreviewOn), onClick = onOpenAppearance)
            PlainDoor(
                stringResource(R.string.privacy_row_stt),
                status.speechToText ?: stringResource(R.string.priv_android_ear),
                onClick = onOpenModels,
            )
            PlainDoor(stringResource(R.string.privacy_row_tts), status.textToSpeech ?: stringResource(R.string.priv_phone_voice), onClick = onOpenModels)
            PlainDoor(stringResource(R.string.privacy_row_embedding), status.embedding ?: phone, last = true, onClick = onOpenModels)
        }
        PlainSection(stringResource(R.string.privacy_never_title), stringResource(R.string.privacy_never_body)) {}
    }
}

@Composable
private fun onOff(on: Boolean): String = stringResource(if (on) R.string.notify_on else R.string.notify_off)
