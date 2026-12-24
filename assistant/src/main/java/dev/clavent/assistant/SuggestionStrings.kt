package dev.clavent.assistant

import dev.clavent.assistant.R

/** The card line, button label and chat request of each rule kind; shared by the card, the notification and the widget. */
fun SuggestionKind.textRes(): Int =
    when (this) {
        SuggestionKind.BILL -> R.string.sugg_bill_text
        SuggestionKind.MISSED_CALL -> R.string.sugg_missed_call_text
        SuggestionKind.MESSAGES -> R.string.sugg_messages_text
        SuggestionKind.DAY_SUMMARY -> R.string.sugg_day_summary_text
        SuggestionKind.MORNING -> R.string.sugg_morning_text
        SuggestionKind.BUDGET_INCOME -> R.string.sugg_budget_income_text
        SuggestionKind.BUDGET_REVIEW -> R.string.sugg_budget_review_text
        SuggestionKind.FIRST_AUTOMATION -> R.string.sugg_first_automation_text
    }

fun SuggestionKind.actionRes(): Int =
    when (this) {
        SuggestionKind.BILL -> R.string.sugg_bill_action
        SuggestionKind.MISSED_CALL -> R.string.sugg_missed_call_action
        SuggestionKind.MESSAGES -> R.string.sugg_messages_action
        SuggestionKind.DAY_SUMMARY -> R.string.sugg_day_summary_action
        SuggestionKind.MORNING -> R.string.sugg_morning_action
        SuggestionKind.BUDGET_INCOME -> R.string.sugg_budget_income_action
        SuggestionKind.BUDGET_REVIEW -> R.string.sugg_budget_review_action
        SuggestionKind.FIRST_AUTOMATION -> R.string.sugg_first_automation_action
    }

fun SuggestionKind.promptRes(): Int =
    when (this) {
        SuggestionKind.BILL -> R.string.sugg_bill_prompt
        SuggestionKind.MISSED_CALL -> R.string.sugg_missed_call_prompt
        SuggestionKind.MESSAGES -> R.string.sugg_messages_prompt
        SuggestionKind.DAY_SUMMARY -> R.string.sugg_day_summary_prompt
        SuggestionKind.MORNING -> R.string.sugg_morning_prompt
        SuggestionKind.BUDGET_INCOME -> R.string.sugg_budget_income_prompt
        SuggestionKind.BUDGET_REVIEW -> R.string.sugg_budget_review_prompt
        SuggestionKind.FIRST_AUTOMATION -> R.string.sugg_first_automation_prompt
    }
