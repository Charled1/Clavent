package dev.clavent.ui.settings

import dev.clavent.diag.ContentRedaction

/**
 * Feedback (About > Feedback): the diagnostics text the user previews before sending. It carries the
 * app version and build, the Android version, the device model, the engine status and the last
 * [FEEDBACK_DIAG_LINE_LIMIT] diagnostic-log lines with secrets redacted by the shared
 * [ContentRedaction] helper. Labels are the caller's localized strings.
 */
data class FeedbackInput(
    val appVersion: String,
    val buildCode: Int,
    val androidVersion: String,
    val deviceModel: String,
    val engineStatus: String,
    val diagLog: String,
)

data class FeedbackLabels(
    val app: String,
    val build: String,
    val android: String,
    val device: String,
    val engine: String,
    val log: String,
)

const val FEEDBACK_DIAG_LINE_LIMIT = 50

fun buildFeedbackText(
    input: FeedbackInput,
    labels: FeedbackLabels,
): String {
    val tail =
        input.diagLog.lines()
            .filter { it.isNotEmpty() }
            .takeLast(FEEDBACK_DIAG_LINE_LIMIT)
            .joinToString("\n") { ContentRedaction.text(it) }
    return buildString {
        appendLine("${labels.app}: ${input.appVersion}")
        appendLine("${labels.build}: ${input.buildCode}")
        appendLine("${labels.android}: ${input.androidVersion}")
        appendLine("${labels.device}: ${input.deviceModel}")
        appendLine("${labels.engine}: ${input.engineStatus}")
        appendLine("--- ${labels.log} ---")
        append(tail)
    }
}
