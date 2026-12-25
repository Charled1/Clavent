package dev.clavent.ui

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityCall
import dev.clavent.engine.CapabilityClient
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.ModelFeature
import dev.clavent.keepalive.needsChatApi
import dev.clavent.voice.WavFiles
import dev.clavent.voice.testSpeech
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Stitch 53: the capability rows now live on the Model services page (53a) and their picks go
 * through the shared sheet (53b); this file keeps the probe the host runs after assigning (and
 * from the sheet's test action), exactly as the old cards ran it on Ata.
 */

private const val PROBE_MS = 250

/** Runs the capability probe for [pick] and reports through [onState] (testing flag + result line). */
internal fun testCapability(
    app: ClaventApp,
    capability: Capability,
    pick: CapabilityPick,
    scope: CoroutineScope,
    onState: (testing: Boolean, testLine: String?) -> Unit,
) {
    val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == pick.provider }
    if (spec == null) {
        onState(false, app.getString(R.string.capability_test_local))
        return
    }
    scope.launch {
        onState(true, null)
        val key = app.dshProviders.key(spec.id)
        val client = CapabilityClient()
        val call = CapabilityCall(spec, pick.model, key)
        val result =
            when (capability) {
                Capability.SPEECH_TO_TEXT -> client.transcribe(call, WavFiles.silent(WavFiles.RATE, PROBE_MS))
                Capability.TEXT_TO_SPEECH -> client.testSpeech(call)
                Capability.EMBEDDING -> client.embed(call, listOf(CapabilityClient.PROBE_TEXT))
                Capability.IMAGE, Capability.VIDEO -> client.probeImage(call)
            }
        val feature = ModelFeature.entries.first { it.capability == capability }
        val lacks = result is CapabilityResult.Failed && result.unsupported()
        if ((result is CapabilityResult.Ok && capability.needsChatApi()) || (lacks && capability.needsChatApi())) {
            app.dshProviders.profiles.update(spec.id, pick.model) { it.copy(probes = it.probes + (feature to !lacks)) }
        }
        val testLine =
            when {
                lacks && capability.needsChatApi() -> app.getString(R.string.profile_lacks, pick.model, app.getString(feature.titleRes()))
                !capability.needsChatApi() && result is CapabilityResult.Ok ->
                    app.getString(R.string.capability_image_test_ok, result.latencyMs)
                else -> capabilityTestText(app, result)
            }
        onState(false, testLine)
    }
}
