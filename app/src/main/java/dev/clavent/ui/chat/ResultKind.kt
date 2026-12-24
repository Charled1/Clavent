package dev.clavent.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.chat.ProviderError
import java.util.Locale

/** Why a stored run result reads differently from ordinary model text. */
internal enum class ResultKind {
    INTERRUPTED,
    TASK_GONE,
    CONDITION_UNMET,
    PROVIDER_UNAVAILABLE,
    QUOTA,
    RATE_LIMITED,
    AUTH_FAILED,
    TIMEOUT,
}

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val HTTP_SERVER_ERROR_MIN = 500
private const val HTTP_SERVER_ERROR_MAX = 599
private const val TASK_GONE_TEXT = "task no longer exists"

/** Provider, auth, rate and timeout errors are short lines; a longer result is model-written text and shows as-is. */
private const val MAX_ERROR_LENGTH = 160

private val ERROR_CODE = Regex("""\b(5\d\d|429|401|403)\b""")

private val ERROR_CONTEXT =
    listOf(
        "http",
        "server",
        "status",
        "upstream",
        "request failed",
        "error",
        "failed",
        "unavailable",
        "provider",
        "endpoint",
    )

private val PROVIDER_WORDS = listOf("upstream", "endpoint", "server", "provider", "failed", "error", "http", "service")

/**
 * Classifies a stored result into a friendly kind, or null when it should show as-is. The stored
 * sentinel texts stay untouched (engine prompts and ledger logic rely on them); this only maps
 * them for the screen.
 */
internal fun resultKind(raw: String?): ResultKind? {
    val text = raw?.lowercase(Locale.ROOT).orEmpty()
    val code = providerErrorCode(raw)
    val short = text.trim().trimEnd('.', '!')
    return when {
        raw.isNullOrBlank() -> null
        AgentTask.conditionUnmet(raw) -> ResultKind.CONDITION_UNMET
        short == TASK_GONE_TEXT -> ResultKind.TASK_GONE
        isInterruptedText(short, text) -> ResultKind.INTERRUPTED
        ProviderError.saysLimitReached(raw) -> ResultKind.QUOTA
        text.length > MAX_ERROR_LENGTH -> null
        isRateLimited(text, code) -> ResultKind.RATE_LIMITED
        isAuthFailed(text, code) -> ResultKind.AUTH_FAILED
        short == "timeout" || short.endsWith("timed out") || short.startsWith("request timed out after ") ||
            short.startsWith("timeout:") || short.endsWith(" timeout") -> ResultKind.TIMEOUT
        isProviderDown(text, code) -> ResultKind.PROVIDER_UNAVAILABLE
        else -> null
    }
}

private fun isInterruptedText(
    short: String,
    text: String,
): Boolean =
    short.startsWith("interrupted:") ||
        text.contains("process ended before a result was recorded") ||
        text.contains("previous chain step was interrupted")

private fun isRateLimited(
    text: String,
    code: Int?,
): Boolean = code == HTTP_TOO_MANY_REQUESTS || text.contains("rate limit") || text.contains("too many requests")

private fun isAuthFailed(
    text: String,
    code: Int?,
): Boolean =
    code == HTTP_UNAUTHORIZED ||
        code == HTTP_FORBIDDEN ||
        text.contains("unauthorized") ||
        text.contains("invalid api key") ||
        text.contains("authentication failed")

private fun isProviderDown(
    text: String,
    code: Int?,
): Boolean =
    (code != null && code in HTTP_SERVER_ERROR_MIN..HTTP_SERVER_ERROR_MAX) ||
        text.contains("upstream request failed") ||
        text.contains("endpoint is unavailable") ||
        (text.contains("unavailable") && PROVIDER_WORDS.any(text::contains))

/** The HTTP-like code a provider error carries (5xx / 429 / 401 / 403), when the text reads as an error. */
internal fun providerErrorCode(raw: String?): Int? {
    val text = raw?.lowercase(Locale.ROOT)
    return if (text == null || ERROR_CONTEXT.none(text::contains)) {
        null
    } else {
        ERROR_CODE.find(text)?.groupValues?.get(1)?.toIntOrNull()
    }
}

/** The friendly string for a stored result, or null to show the raw text unchanged. */
internal fun friendlyResult(raw: String?): Int? =
    when (resultKind(raw)) {
        ResultKind.INTERRUPTED -> R.string.result_interrupted
        ResultKind.TASK_GONE -> R.string.result_task_gone
        ResultKind.CONDITION_UNMET -> R.string.result_condition_unmet
        ResultKind.PROVIDER_UNAVAILABLE ->
            if (providerErrorCode(raw) != null) {
                R.string.result_provider_unavailable_code
            } else {
                R.string.result_provider_unavailable
            }

        ResultKind.QUOTA -> R.string.cl_quota
        ResultKind.RATE_LIMITED -> R.string.result_rate_limited
        ResultKind.AUTH_FAILED -> R.string.result_auth_failed
        ResultKind.TIMEOUT -> R.string.result_timeout
        null -> null
    }

/** A run result recorded for a task that no longer exists; the thread and timeline never show these. */
internal fun isDeletedTaskResult(raw: String?): Boolean = resultKind(raw) == ResultKind.TASK_GONE

/**
 * A reply that is only one of the fixed outcome lines (a condition that did not hold, a used up model limit) becomes
 * a notice in the user's language. Everything else the model wrote stays as it is.
 */
internal fun ChatItem.inPlainWords(say: (Int) -> String): ChatItem {
    if (this !is ChatItem.Assistant || text.length > MAX_ERROR_LENGTH) return this
    return when (resultKind(text)) {
        ResultKind.CONDITION_UNMET -> ChatItem.Notice(key, say(R.string.result_condition_unmet))
        ResultKind.QUOTA -> ChatItem.Notice(key, say(R.string.cl_quota), isError = true, NoticeAction.CHANGE_MODEL)
        else -> this
    }
}

private val BOLD_STARS = Regex("""\*\*+""")
private val BOLD_UNDERSCORES = Regex("""__+""")
private val HEADING_MARKER = Regex("""(?m)^[ \t]{0,3}#{1,6}[ \t]+""")

/** A reasoning preview without its markdown markers (`**`, `__`, a leading heading `#`). */
internal fun stripReasoningMarkdown(text: String): String =
    HEADING_MARKER.replace(BOLD_UNDERSCORES.replace(BOLD_STARS.replace(text, ""), ""), "")

/** A stored run result as the screen shows it: friendly wording when recognised, raw otherwise. */
@Composable
internal fun displayResultText(raw: String): String {
    val res = friendlyResult(raw) ?: return raw
    val code = providerErrorCode(raw)
    return if (res == R.string.result_provider_unavailable_code && code != null) {
        stringResource(res, code)
    } else {
        stringResource(res)
    }
}
