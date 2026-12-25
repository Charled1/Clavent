package dev.clavent.ui.pages

import dev.clavent.ClaventApp
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.PlanRow
import dev.clavent.chat.ChatItem
import dev.clavent.chat.NoticeAction
import dev.clavent.health.HealthMetric
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.invest.AssetClass
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import dev.clavent.memory.MemoryKind
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.trace.TraceStep
import dev.clavent.ui.futures.StrategySamples
import dev.clavent.ui.mind.MindSample
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth

/** Made-up records that fill the pages [PageShotsTest] draws; nothing here comes from a real person. */
internal object PageSamples {
    private const val HOUR = 3_600_000L

    fun fill(app: ClaventApp) {
        step("tasks") { tasks(app) }
        // Room refuses the main thread, as on the phone.
        kotlin.concurrent.thread { stored(app) }.join()
        step("feed") { feed(app) }
        step("traces") { traces(app) }
        step("chat") { chat(app) }
    }

    private fun stored(app: ClaventApp) {
        step("budget") { budget(app) }
        step("invest") { invest(app) }
        step("health") { health(app) }
        step("memory") { memory(app) }
        step("lists") { lists(app) }
        step("strategies") { strategies(app) }
    }

    private fun strategies(app: ClaventApp) {
        StrategySamples.strategies.forEach(app.futures.store::saveStrategy)
        app.futures.store.saveStrategyTrades(StrategySamples.trades)
    }

    /** One area that cannot be filled under Robolectric leaves its page empty; the rest still draw. */
    private fun step(
        name: String,
        block: () -> Unit,
    ) {
        runCatching(block).onFailure { println("SAMPLE-FAIL $name: $it") }
    }

    private fun tasks(app: ClaventApp) {
        val now = System.currentTimeMillis()
        listOf(
            AgentTask(
                "s1",
                "Sabah özeti",
                "Bugünün takvimini ve havayı özetle.",
                Trigger("daily", time = "08:00"),
                lastRunAt = now - 5 * HOUR,
                lastResult = "Bugün iki toplantın var; hava 14 derece ve açık.",
                lastOk = true,
            ),
            AgentTask("s2", "Fiyat takibi", "Kulaklığın fiyatını kontrol et.", Trigger("interval", minutes = 180), lastRunAt = now - HOUR, lastResult = "Sayfa açılamadı.", lastOk = false),
            AgentTask("s3", "Haftalık bütçe", "Haftalık harcamaları özetle.", Trigger("weekly", time = "20:00", days = listOf(7)), enabled = false),
            AgentTask("s4", "Çöp günü", "Çöpü çıkar.", Trigger("once", at = LocalDate.now().plusDays(1).toString() + " 21:00"), remindOnly = true),
        ).forEach(app.tasks::upsert)
    }

    private fun budget(app: ClaventApp) {
        val today = LocalDate.now()

        fun row(
            back: Long,
            lira: Long,
            kind: Kind,
            category: String,
            note: String,
        ) = Entry(today.minusDays(back), lira * 100, kind, category, note, "Kart")
        val rows =
            listOf(
                row(16, 52_000, Kind.INCOME, "Maaş", "Aylık maaş"),
                row(15, 14_500, Kind.FIXED, "Kira", "Ev kirası"),
                row(9, 860, Kind.FIXED, "Fatura", "İnternet"),
                row(6, 1_940, Kind.VARIABLE, "Market", "Haftalık alışveriş"),
                row(3, 620, Kind.VARIABLE, "Yemek", "Akşam yemeği"),
                row(2, 410, Kind.VARIABLE, "Ulaşım", "Taksi"),
                row(1, 385, Kind.VARIABLE, "Market", "Meyve ve sebze"),
                row(0, 145, Kind.VARIABLE, "Kahve", "Kafe"),
            )
        rows.groupBy { YearMonth.from(it.date) }.forEach { (ym, list) ->
            app.budgetStore.update(ym) { month ->
                month.copy(
                    plan = listOf(PlanRow("Market", Kind.VARIABLE, 800_000), PlanRow("Yemek", Kind.VARIABLE, 400_000)),
                    entries = month.entries + list,
                )
            }
        }
    }

    private fun invest(app: ClaventApp) {
        val day = LocalDate.now().minusDays(30)

        fun buy(
            cls: AssetClass,
            symbol: String,
            name: String,
            quantity: String,
            price: String,
        ) = app.invest.addTrade(cls, symbol, name, TradeSide.BUY, BigDecimal(quantity), BigDecimal(price), BigDecimal.ZERO, day, TradeSource.MANUAL, null)
        buy(AssetClass.GOLD, "GRAM", "Gram altın", "12", "5800")
        buy(AssetClass.BIST, "THYAO", "Türk Hava Yolları", "120", "291.5")
        buy(AssetClass.FUND, "AFT", "Teknoloji fonu", "4000", "1.24")
    }

    private fun health(app: ClaventApp) =
        runBlocking {
            val now = System.currentTimeMillis()
            for (d in 0L..6L) {
                val at = now - d * 24 * HOUR - HOUR
                app.health.upsert(Measurement(metric = HealthMetric.PULSE, takenAt = at, reading = Reading(66.0 + d), source = "manual"))
                app.health.upsert(Measurement(metric = HealthMetric.STEPS, takenAt = at, reading = Reading(6200.0 + 420 * d), source = "manual"))
                app.health.upsert(Measurement(metric = HealthMetric.SLEEP, takenAt = at, reading = Reading(410.0 + 9 * d, quality = 78), source = "manual"))
                app.health.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at, reading = Reading(121.0 + d, 78.0), source = "manual"))
            }
        }

    private fun memory(app: ClaventApp) {
        app.userMemory.save(MemoryKind.FACT, "Ankara'da yaşıyor ve sabahları erken kalkıyor.")
        app.userMemory.save(MemoryKind.FACT, "Kedisinin adı Pamuk.")
        app.userMemory.save(MemoryKind.PREFERENCE, "Cevapların kısa ve Türkçe olmasını istiyor.")
        app.userMemory.save(MemoryKind.PREFERENCE, "Toplantıları öğleden sonraya koymayı seviyor.")
    }

    private fun lists(app: ClaventApp) {
        app.checklists.upsert("Alışveriş", "- [x] Süt\n- [ ] Yumurta\n- [ ] Kahve", source = "manual")
        app.checklists.upsert("Yolculuk", "- [ ] Pasaport\n- [ ] Şarj aleti\n- [x] Bilet", source = "reply")
    }

    private fun feed(app: ClaventApp) {
        val now = System.currentTimeMillis()
        listOf(
            ProactiveCard("p1", CardSource.RULE, Kinds.BILL, "İnternet faturası", "Son ödeme tarihi yarın: 860 TL.", "Faturayı hatırlat", now - HOUR, Route.NOTIFY),
            ProactiveCard("p2", CardSource.RULE, Kinds.MISSED_CALL, "Cevapsız arama", "Ayşe seni iki kez aradı.", "Geri ara", now - 3 * HOUR, Route.FEED),
            ProactiveCard("p3", CardSource.TASK, Kinds.TASK_PREFIX + "s1", "Sabah özeti", "Bugün iki toplantın var; hava 14 derece ve açık.", null, now - 5 * HOUR, Route.FEED),
        ).forEach(app.proactiveFeed::add)
        app.settings.setProactiveEnabled(true)
        val sample = MindSample.memory()
        app.mind.store.update { sample }
    }

    private fun traces(app: ClaventApp) {
        val now = System.currentTimeMillis()
        listOf("Takvimi kontrol et" to false, "Fiyatı karşılaştır" to true).forEach { (title, failed) ->
            val id = app.traces.start("dsh", title)
            app.traces.step(id, TraceStep(now, "tool", "calendar_list", "2 etkinlik bulundu", 420))
            app.traces.step(id, TraceStep(now, "tool", "web_search", "Sayfa yanıt vermedi", 2400, failed))
            app.traces.finish(id, tokens = 4_200, isError = failed)
        }
    }

    /** The transcript has no public writer outside a live turn, so the sample goes straight into its state. */
    private fun chat(app: ClaventApp) {
        val run = app.chat.current.value
        val field = run.javaClass.getDeclaredField("_items").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(run) as MutableStateFlow<List<ChatItem>>).value =
            listOf(
                ChatItem.User("u1", "Yarın için hava nasıl, şemsiye alayım mı?"),
                ChatItem.Tool("t1", "weather_get", "Ankara · yarın", "Parçalı bulutlu, 14°C"),
                ChatItem.Assistant("a1", "Yarın Ankara **14 derece** ve parçalı bulutlu.\n\n- Yağmur ihtimali %10\n- Rüzgâr hafif\n\nŞemsiyeye gerek yok."),
                ChatItem.User("u2", "Harika, sabah 9'a toplantı hatırlatıcısı kur."),
                ChatItem.Assistant("a2", "Kurdum: yarın 09:00, \"Toplantı\"."),
                ChatItem.Notice("n1", "Bağlantı koptu, yanıt yarım kalmış olabilir.", isError = true, action = NoticeAction.RETRY_LAST),
            )
    }
}
