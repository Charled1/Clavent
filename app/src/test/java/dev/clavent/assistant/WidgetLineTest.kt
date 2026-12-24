package dev.clavent.assistant

import dev.clavent.assistant.R
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetLineTest {
    private val label: (String) -> String = { if (it == "com.whatsapp") "WhatsApp" else it }

    @Test fun widget_hides_content() {
        assertEquals(
            WidgetLine.Res(R.string.widget_sugg_bill),
            widgetLine(Suggestion.Rule("bill:x:d", SuggestionKind.BILL, "Enerjisa — 412 TL"), label),
        )
        assertEquals(
            WidgetLine.Res(R.string.widget_sugg_missed),
            widgetLine(Suggestion.Rule("missed:1:d", SuggestionKind.MISSED_CALL, "Annem"), label),
        )
    }

    @Test fun widget_messages_uses_app_label() =
        assertEquals(
            WidgetLine.Res(R.string.sugg_messages_text, "WhatsApp"),
            widgetLine(Suggestion.Rule("messages:com.whatsapp:d", SuggestionKind.MESSAGES, "com.whatsapp"), label),
        )

    @Test fun widget_time_cards_use_card_text() =
        assertEquals(
            WidgetLine.Res(R.string.sugg_morning_text),
            widgetLine(Suggestion.Rule("morning:d", SuggestionKind.MORNING, null), label),
        )

    @Test fun widget_clavent_card_text() =
        assertEquals(
            WidgetLine.Text("Kargon yarın geliyor"),
            widgetLine(Suggestion.Claude("c", "Kargon yarın geliyor", "a", "p"), label),
        )

    @Test fun widget_empty_asks() = assertEquals(WidgetLine.Res(R.string.widget_hint), widgetLine(null, label))
}
