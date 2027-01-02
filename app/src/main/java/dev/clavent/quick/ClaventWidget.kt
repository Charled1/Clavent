package dev.clavent.quick

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.SizeF
import android.widget.RemoteViews
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.assistant.DayPart
import dev.clavent.assistant.Suggestion
import dev.clavent.assistant.WidgetLine
import dev.clavent.assistant.dayPart
import dev.clavent.assistant.widgetLine
import dev.clavent.budget.Money
import dev.clavent.budget.budgetWidgetSuffix
import dev.clavent.budget.ui.MainMoneyLabels
import dev.clavent.tools.apps.InstalledApps
import java.time.LocalTime

/**
 * Home screen widget (ADR-0014, ADR-0016): a greeting with the top suggestion, then a bar that opens the quick chat
 * with buttons for voice and a new chat. Plain RemoteViews. It is redrawn when the suggestions change and when the
 * part of the day changes. Tapping the suggestion only opens the empty chat; the widget never sends a request.
 */
class ClaventWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray,
    ) {
        // The engine lives in memory: after a cold start it has nothing yet and the line asks instead.
        val top = (context.applicationContext as? ClaventApp)?.currentTopSuggestion()
        ids.forEach { manager.updateAppWidget(it, views(context, top)) }
    }

    companion object {
        private val gate = RedrawGate()

        /** Redraws every placed widget with [top] (null: no suggestion). */
        fun refresh(
            context: Context,
            top: Suggestion?,
        ) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ClaventWidget::class.java))
            if (ids.isEmpty()) return
            // Every incoming notification republishes the suggestions; redraw only when what the widget shows changed.
            if (!gate.changed(lineText(context, top), greeting(context))) return
            val views = views(context, top)
            ids.forEach { manager.updateAppWidget(it, views) }
        }

        /**
         * Two layouts on Android 12+: a widget placed one cell high (the old 4×1 bar) shows the suggestion as the bar's
         * own text; a taller one adds the greeting line. Older Android always gets the tall one.
         */
        private fun views(
            context: Context,
            top: Suggestion?,
        ): RemoteViews {
            val text = lineText(context, top)
            val newChat =
                activity(
                    context,
                    12,
                    Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_NEW_CHAT)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                )
            val quick = activity(context, 10, QuickChatActivity.intent(context, null))
            val voice =
                activity(
                    context,
                    11,
                    Intent(
                        context,
                        QuickChatActivity::class.java,
                    ).setAction(QuickChatActivity.ACTION_VOICE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            val tall =
                RemoteViews(context.packageName, R.layout.widget_clavent).apply {
                    setTextViewText(R.id.widget_greeting, greeting(context))
                    setTextViewText(R.id.widget_suggestion, text)
                    setOnClickPendingIntent(R.id.widget_top, newChat)
                    setOnClickPendingIntent(R.id.widget_ask, quick)
                    setOnClickPendingIntent(R.id.widget_voice, voice)
                    setOnClickPendingIntent(R.id.widget_new, newChat)
                }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return tall
            val small =
                RemoteViews(context.packageName, R.layout.widget_clavent_small).apply {
                    setTextViewText(R.id.widget_bar_text, text)
                    // With a suggestion the bar leads to the empty chat (the card); without one it is the quick chat as before.
                    setOnClickPendingIntent(R.id.widget_ask, if (top != null) newChat else quick)
                    setOnClickPendingIntent(R.id.widget_voice, voice)
                    setOnClickPendingIntent(R.id.widget_new, newChat)
                }
            return RemoteViews(mapOf(SizeF(180f, 40f) to small, SizeF(180f, 100f) to tall))
        }

        private fun lineText(
            context: Context,
            top: Suggestion?,
        ): String =
            when (val line = widgetLine(top) { pkg -> InstalledApps(context).label(pkg) ?: pkg }) {
                is WidgetLine.Text -> line.text
                is WidgetLine.Res -> if (line.arg != null) context.getString(line.id, line.arg) else context.getString(line.id)
            }

        private fun greeting(context: Context): String {
            val hello =
                context.getString(
                    when (dayPart(LocalTime.now().hour)) {
                        DayPart.MORNING -> R.string.greet_morning
                        DayPart.AFTERNOON -> R.string.greet_afternoon
                        DayPart.EVENING -> R.string.greet_evening
                        DayPart.NIGHT -> R.string.greet_night
                    },
                )
            val app = context.applicationContext as? ClaventApp
            val name = app?.settings?.userName?.value?.trim().orEmpty()
            val greeting = if (name.isEmpty()) hello else context.getString(R.string.greet_named, hello, name)
            // Today's budget number is the user's own and stays on the home screen (never the lock screen).
            val budget = budgetWidgetSuffix(app?.budgetDesk?.today?.get())
            val withBudget = if (budget == null) greeting else context.getString(R.string.widget_budget_left, greeting, "$budget ${Money.unit}")
            // The main balance too (user decisions 2026-12-06), masked while "Tutarları gizle" is on.
            val main = app?.let { MainMoneyLabels.strip(it.budgetDesk.balance.get(), it.mainMoneyPrefs.hideAmounts.value) }
            return if (main == null) withBudget else withBudget + " · " + context.getString(R.string.mm_widget, main)
        }

        private fun activity(
            context: Context,
            code: Int,
            intent: Intent,
        ) = PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** Remembers the last drawn line and greeting; true when either changed (always true the first time). */
internal class RedrawGate {
    private var last: Pair<String, String>? = null

    @Synchronized
    fun changed(
        text: String,
        greeting: String,
    ): Boolean = (text to greeting).let { now -> (now != last).also { last = now } }
}
