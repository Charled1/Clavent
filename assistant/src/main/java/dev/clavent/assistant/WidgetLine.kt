package dev.clavent.assistant

import dev.clavent.assistant.R

/** The widget's suggestion line: a string resource (with an optional argument) or Haiku's own card text. */
sealed interface WidgetLine {
    data class Res(val id: Int, val arg: String? = null) : WidgetLine

    data class Text(val text: String) : WidgetLine
}

/**
 * What the home screen shows for [top]. Bills and missed calls get a generic line: the home screen is not the place
 * for an amount or a caller's name, the card in the app has the details. No suggestion: "Ask Claude".
 */
fun widgetLine(
    top: Suggestion?,
    appLabel: (String) -> String,
): WidgetLine =
    when (top) {
        null -> WidgetLine.Res(R.string.widget_hint)
        is Suggestion.Claude -> WidgetLine.Text(top.text)
        is Suggestion.Rule ->
            when (top.kind) {
                SuggestionKind.BILL -> WidgetLine.Res(R.string.widget_sugg_bill)
                SuggestionKind.MISSED_CALL -> WidgetLine.Res(R.string.widget_sugg_missed)
                SuggestionKind.MESSAGES -> WidgetLine.Res(top.kind.textRes(), appLabel(top.subject.orEmpty()))
                else -> WidgetLine.Res(top.kind.textRes())
            }
    }
