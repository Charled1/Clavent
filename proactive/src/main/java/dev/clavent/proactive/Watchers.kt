package dev.clavent.proactive

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.country.Home
import dev.clavent.invest.AssetClass
import java.math.BigDecimal
import java.util.Locale

/**
 * The ready-made watchers of spec §5.3: ordinary feed tasks with fixed ids, so the Settings switch can add and remove
 * them and they still show (and can be edited) on the Automation screen. They run on the chat model, which has web tools.
 */
object Watchers {
    const val TRENDS_ID = "pro-trends"
    const val EARNINGS_ID = "pro-earnings"
    private const val MAX_SYMBOLS = 10

    fun trends(): AgentTask =
        AgentTask(
            id = TRENDS_ID,
            name = "Gündem",
            prompt =
                "Use the web tools to find what people in ${Home.now.name(Locale.ENGLISH)} and on X (Twitter) talk about most today. " +
                    "At most 5 points, one line each: the topic and why it is talked about. Invent no source; leave out what you cannot find. Write in ${Home.now.language}.",
            trigger = Trigger("daily", time = "09:00"),
            deliver = AgentTask.DELIVER_FEED,
        )

    /**
     * Earnings of the stocks the user holds (user decision 2026-11-29): no typed list. Each run asks the portfolio tool
     * for the BIST holdings, so a new buy is followed and a sold stock drops out. Other stocks: a daily task of their own.
     */
    fun earnings(): AgentTask =
        AgentTask(
            id = EARNINGS_ID,
            name = "Bilanço",
            prompt =
                "Önce portfolio_status aracını class=bist ile çağır ve yatırımımdaki hisseleri al; yalnız adedi 0'dan büyük " +
                    "olanları say (en fazla $MAX_SYMBOLS). Sonra web araçlarıyla bu hisselerin son 24 saatte açıklanan bilançolarını ara. " +
                    "Açıklanan her bilanço için en fazla 5 madde yaz: gelir, kâr, beklentiye göre durum ve kısa yorum. " +
                    "Yatırımda olmayan hisseye bakma. Sayı uydurma; kaynakta olmayanı yazma.",
            trigger = Trigger("daily", time = "18:00"),
            condition = "Yatırımda hisse yoksa ya da yeni açıklanan bir bilanço yoksa koşul sağlanmadı.",
            deliver = AgentTask.DELIVER_FEED,
        )

    /** The BIST symbols the user holds shares of, sorted; [assets] = (class, symbol, quantity). */
    fun heldStocks(assets: List<Triple<AssetClass, String, BigDecimal>>): List<String> = assets.filter { it.first == AssetClass.BIST && it.third.signum() > 0 }.map { it.second }.distinct().sorted()
}
