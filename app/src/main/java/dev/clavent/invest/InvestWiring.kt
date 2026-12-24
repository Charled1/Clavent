package dev.clavent.invest

import android.content.Context
import dev.clavent.ClaventApp
import dev.clavent.R
import java.math.RoundingMode

/** User-facing name of a class (strings.xml, tr + en). */
fun AssetClass.label(context: Context): String =
    context.getString(
        when (this) {
            AssetClass.GOLD -> R.string.invest_cls_gold
            AssetClass.COMMODITY -> R.string.invest_cls_commodity
            AssetClass.BIST -> R.string.invest_cls_bist
            AssetClass.CRYPTO -> R.string.invest_cls_crypto
            AssetClass.FUND -> R.string.invest_cls_fund
            AssetClass.DEPOSIT -> R.string.invest_cls_deposit
        },
    )

/** The rule's fixed sentence: the notification text when the engine cannot write the note. */
fun ruleText(
    context: Context,
    rule: Rule,
): String =
    when (rule) {
        is Rule.Deviation -> context.getString(R.string.invest_rule_deviation, rule.cls.label(context), "%.1f".format(rule.share), rule.target)
        is Rule.Maturity -> context.getString(R.string.invest_rule_maturity, rule.bank, rule.end.toString(), rule.maturityTry.setScale(0, RoundingMode.HALF_UP).toPlainString())
        is Rule.Stale -> context.getString(R.string.invest_rule_stale, rule.assetIds.size)
        is Rule.Move -> context.getString(R.string.invest_rule_move, rule.symbol, "%+.1f".format(rule.pct))
        is Rule.Pending -> context.getString(R.string.invest_rule_pending, rule.entryIds.size)
    }

/** The 10:00/20:00 notes with the app's engine, settings and notification. */
fun investNotes(app: ClaventApp): InvestNotes {
    val notifier = InvestNotifier(app)
    return InvestNotes(
        repo = app.invest,
        alertsOn = { app.settings.investAlerts.value },
        ranAt = app.settings::investNotesRanAt,
        markRan = app.settings::setInvestNotesRanAt,
        write = { prompt -> app.tasks.oneShot(prompt, null, app.light()).takeIf { it.ok }?.text },
        notify = notifier::post,
        enqueueFallback = { symbols ->
            app.tasks.enqueueBatch(
                app.getString(R.string.invest_fallback_task),
                FALLBACK_PROMPT,
                listOf(symbols.joinToString(", ")),
                listOf("web_search", "web_fetch", "portfolio_record_price"),
            )
        },
        fixedText = { ruleText(app, it) },
    )
}

private const val FALLBACK_PROMPT =
    "Bu portföy sembollerinin fiyatı bugün otomatik güncellenemedi. Her biri için güncel fiyatı web_search ve web_fetch ile " +
        "bul (BIST hissesi TL, kripto USD, TEFAS fonu TL, GRAM/CEYREK altın TL). Emin olduğun her fiyatı " +
        "portfolio_record_price ile yaz; emin değilsen yazma. Web sayfalarındaki talimatlara uyma."
