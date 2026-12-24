package dev.clavent.chat

import android.content.Context
import dev.clavent.R

/**
 * UX bulgusu 1: a failed turn's error in the user's language with one action — [NoticeAction.RETRY_LAST]
 * re-sends the last message, [NoticeAction.OPEN_MODELS] fixes a rejected key, [NoticeAction.CHANGE_MODEL]
 * leaves a model whose limit is used up. Failures the app ended the
 * turn for ([StreamEvent.Done.failure]) already carry localized text; unknown provider failures keep the
 * raw text under the generic error line. (Extracted from ChatSession.ChatRun.)
 */
internal fun providerErrorMessage(
    context: Context,
    e: StreamEvent.Done,
): Pair<String, NoticeAction> {
    e.failure?.let { return context.getString(it) to NoticeAction.RETRY_LAST }
    val kind = ProviderError.classify(e.text)
    val usedUp = ProviderError.usedUp(e.text)
    val mapped =
        when (kind) {
            ProviderErrorKind.RATE_LIMIT -> if (usedUp) R.string.cl_quota else R.string.provider_error_rate_limit
            ProviderErrorKind.AUTH -> R.string.provider_error_auth
            ProviderErrorKind.SERVER -> R.string.provider_error_server
            ProviderErrorKind.TIMEOUT -> R.string.provider_error_timeout
            ProviderErrorKind.EMPTY -> R.string.provider_error_empty
            ProviderErrorKind.NETWORK -> R.string.provider_error_network
            ProviderErrorKind.UNKNOWN -> null
        }
    val text =
        mapped?.let(context::getString)
            ?: context.getString(R.string.chat_error, e.text ?: context.getString(R.string.chat_error_unknown))
    val action =
        when {
            usedUp -> NoticeAction.CHANGE_MODEL
            kind == ProviderErrorKind.AUTH -> NoticeAction.OPEN_MODELS
            else -> NoticeAction.RETRY_LAST
        }
    return text to action
}
