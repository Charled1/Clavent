package dev.clavent.quick

import android.content.Context
import android.content.Intent
import java.security.MessageDigest
import java.util.UUID

/**
 * Allowlist for extras arriving at exported entry activities (G0/S3).
 *
 * `QuickChatActivity` must stay exported for PROCESS_TEXT / SEND, so any app can start it.
 * Its custom extras are therefore honored only on intents our own code created, marked with
 * the per-install nonce from [EntryTokens]: an outside app can share text or a stream (the
 * standard extras), but cannot inject a typed prompt, a screen context, or auto-start voice.
 * The launcher shortcut's public voice action carries no nonce (XML shortcuts cannot carry
 * extras) and stays honored — it only opens the sheet in voice mode.
 */
object EntryIntents {
    const val MAX_CONTEXT_CHARS = 2_000
    const val MAX_PROPOSAL_ID_CHARS = 64

    /** A prompt pre-typed by the sender counts only from our own intents. */
    fun quickPrompt(
        internalEntry: Boolean,
        prompt: String?,
    ): String? = if (internalEntry) prompt else null

    /** Screen context counts only from our own intents, and is capped. */
    fun quickContext(
        internalEntry: Boolean,
        context: String?,
    ): String? = if (internalEntry) context?.take(MAX_CONTEXT_CHARS) else null

    /** Voice autostart: our own extra, or the public launcher-shortcut action. */
    fun quickVoice(
        internalEntry: Boolean,
        voiceExtra: Boolean,
        action: String?,
        voiceAction: String,
    ): Boolean = action == voiceAction || (internalEntry && voiceExtra)

    /** A futures proposal or strategy id from an intent extra: short, blank-free, id-shaped only. */
    fun proposalId(raw: String?): String? =
        raw?.takeIf { it.length in 1..MAX_PROPOSAL_ID_CHARS && it.matches(Regex("[A-Za-z0-9_-]+")) }
}

/**
 * Per-install marker for intents this app created itself ([QuickChatActivity.intent]).
 * The nonce lives in app-private preferences and never leaves through a tool result;
 * receivers compare it in constant time. A forged explicit intent from another app does
 * not know it, so its custom extras are ignored by [EntryIntents].
 */
object EntryTokens {
    /** Intent extra carrying the nonce (G2/A1 seam): QuickChatActivity stamps it, receivers compare it here. */
    const val EXTRA_ENTRY_NONCE = "dev.clavent.extra.ENTRY_NONCE"

    private const val PREFS = "entry_tokens"
    private const val KEY_NONCE = "nonce"

    /** The nonce to stamp on an outgoing internal intent (created on first use). */
    @Synchronized
    fun nonce(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_NONCE, null)?.let { return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_NONCE, generated).apply()
        return generated
    }

    /** True when [intent] carries the nonce this install stamps on its own intents. */
    fun isInternal(
        context: Context,
        intent: Intent,
    ): Boolean {
        val expected =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_NONCE, null) ?: return false
        val provided = intent.getStringExtra(EXTRA_ENTRY_NONCE) ?: return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), provided.toByteArray(Charsets.UTF_8))
    }
}
