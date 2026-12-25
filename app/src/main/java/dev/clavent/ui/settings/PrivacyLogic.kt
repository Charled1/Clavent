package dev.clavent.ui.settings

import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.cleanCapabilityPick

/**
 * Privacy page (About > Privacy): the live setting values the page must show instead of a blanket
 * claim — whether screen memory records, whether a screen look waits for the user's tap, which model
 * route prompts go to, and whether each speech/embedding capability runs on the phone or remotely.
 * Text lives in `strings.xml`; this builder only resolves the current values.
 */
data class PrivacySnapshot(
    val screenMemoryOn: Boolean,
    val screenLookPreviewOn: Boolean,
    val modelProvider: String,
    val modelModel: String,
    val picks: CapabilityPicks,
)

/** The resolved values shown on the page; a null capability value means the on-phone path. */
data class PrivacyStatus(
    val screenMemoryOn: Boolean,
    val screenLookPreviewOn: Boolean,
    val modelRoute: String,
    val speechToText: String?,
    val textToSpeech: String?,
    val embedding: String?,
)

fun privacyStatus(snapshot: PrivacySnapshot): PrivacyStatus =
    PrivacyStatus(
        screenMemoryOn = snapshot.screenMemoryOn,
        screenLookPreviewOn = snapshot.screenLookPreviewOn,
        modelRoute =
            listOf(snapshot.modelProvider, snapshot.modelModel)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(" · "),
        speechToText = capabilityValue(snapshot.picks.speechToText),
        textToSpeech = capabilityValue(snapshot.picks.textToSpeech),
        embedding = capabilityValue(snapshot.picks.embedding),
    )

private fun capabilityValue(pick: CapabilityPick?): String? = cleanCapabilityPick(pick)?.let { "${it.provider} · ${it.model}" }
