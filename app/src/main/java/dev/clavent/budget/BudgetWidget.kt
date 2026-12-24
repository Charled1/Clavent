package dev.clavent.budget

/** Today's remaining amount for the widget's greeting line; null when there is no number to show (nothing recorded yet). */
fun budgetWidgetSuffix(p: Pool?): String? = p?.takeIf { it.known && it.daysLeft > 0 }?.let { Money.format(it.todayLeft) }
