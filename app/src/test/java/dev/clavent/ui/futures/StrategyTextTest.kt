package dev.clavent.ui.futures

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clavent.MainActivity
import dev.clavent.futures.FuturesNotifier
import dev.clavent.futures.MarketRegime
import dev.clavent.futures.Side
import dev.clavent.futures.StrategyPlan
import dev.clavent.futures.StrategyStep
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.StrategyTrade
import dev.clavent.futures.Timeframe
import dev.clavent.futures.changesFrom
import dev.clavent.notify.QuietHours
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Locale

/** ADR-0080: how a strategy's life reads on the page and in its notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "tr")
class StrategyTextTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val locale = Locale.getDefault()
    private val proven = StrategyStep(0, StrategyStepKind.PROVEN, 36, 0.49)
    private val plan = StrategyPlan(Timeframe.H1, "close > open", null, 1.5, 2.5, 36)

    @Before fun fixLocale() = Locale.setDefault(Locale.forLanguageTag("tr-TR"))

    @After fun restoreLocale() = Locale.setDefault(locale)

    @Test fun `every step has a title and a reason in words`() {
        for (kind in StrategyStepKind.entries) {
            val step = StrategyStep(0, kind, 12, -0.31)
            assertTrue(kind.name, strategyStepTitle(app, "Gece kırılımı", step).startsWith("Gece kırılımı "))
            val why = strategyStepWhy(app, step)
            assertTrue("$kind: $why", why.endsWith(".") && "%" !in why)
        }
        assertEquals("Piyasa değişti.", strategyStepWhy(app, StrategyStep(0, StrategyStepKind.RETIRED_BY_AGENT, note = "Piyasa değişti.")))
    }

    @Test fun `a variant says what it changed and what replaced its parent`() {
        assertEquals("giriş koşulu, piyasa koşulu", changesText(app, plan.copy(long = "close > 1", regimes = listOf(MarketRegime.UP)).changesFrom(plan)))
        assertEquals("Aynı canlı fiyatlarda Sabırlı gece daha iyi sonuç verdi.", strategyStepWhy(app, StrategyStep(0, StrategyStepKind.REPLACED, note = "Sabırlı gece")))
        assertEquals("Yükseliş", regimeText(app, MarketRegime.UP))
        assertEquals(null, regimeText(app, MarketRegime.UNKNOWN))
    }

    @Test fun `times and shares are written for people`() {
        assertEquals("36 saat", holdText(app, plan))
        assertEquals("3 gün", holdText(app, plan.copy(timeframe = Timeframe.H4, maxBars = 18)))
        assertEquals("1 saat", holdText(app, plan.copy(timeframe = Timeframe.M15, maxBars = 1)))
        val candles = Timeframe.entries.map { candlesText(app, it) }
        assertEquals(listOf("15 dakikalık mum", "1 saatlik mum", "4 saatlik mum", "Günlük mum"), candles)
        assertEquals("%48", wholePercent(0.48, Locale.forLanguageTag("tr-TR")))
        assertEquals("48%", wholePercent(0.48, Locale.US))
        assertEquals("2,5", factorText(2.5, Locale.forLanguageTag("tr-TR")))
        assertEquals("11 Ağu 2026", yearDateText(Instant.parse("2026-08-11T09:00:00Z").toEpochMilli(), Locale.forLanguageTag("tr-TR")))
        val trade = StrategyTrade("S1", "ETHUSDT", Side.LONG, Instant.parse("2026-12-18T11:00:00Z").toEpochMilli(), 1.0, 0.9, 1.2, 0.1)
        assertEquals("açık · 18 Ara 14:00", tradeStateText(app, trade))
        assertEquals("ETH", coinName(trade.symbol))
    }

    @Test
    @Config(qualifiers = "en")
    fun `one trade is not many in English`() {
        assertTrue(strategyStepWhy(app, StrategyStep(0, StrategyStepKind.FAILED_FEW, 1)).contains("1 trade "))
        assertTrue(strategyStepWhy(app, StrategyStep(0, StrategyStepKind.FAILED_FEW, 2)).contains("2 trades "))
        assertEquals("1-hour candles", candlesText(app, Timeframe.H1))
    }

    private fun notices(): List<Notification> = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    private fun quiet(on: Boolean) =
        app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(QuietHours.KEY_ENABLED, on).putString(QuietHours.KEY_FROM, "00:00").putString(QuietHours.KEY_TO, "23:59").commit()

    @Test fun `a proof is told with its numbers and opens that strategy`() {
        quiet(false)
        val notifier = FuturesNotifier(app)
        notifier.strategyStep(StrategySamples.night, StrategyStep(0, StrategyStepKind.FAILED_LOSS, 20, -0.2))
        notifier.strategyStep(StrategySamples.night, StrategyStep(0, StrategyStepKind.RETIRED_BY_USER))
        assertTrue("daily work and the user's own tap stay quiet", notices().isEmpty())

        notifier.strategyStep(StrategySamples.night, proven)
        val notice = notices().single()
        assertEquals("Gece kırılımı kanıtlandı", shadowOf(notice).contentTitle)
        assertTrue(shadowOf(notice).contentText.contains("36 sanal işlemde ortalama +0,49R"))
        val intent = shadowOf(notice.contentIntent).savedIntent
        assertEquals("S4", intent.getStringExtra(MainActivity.EXTRA_STRATEGY))
        assertEquals("FUTURES", intent.getStringExtra(MainActivity.EXTRA_TAB))
    }
}
