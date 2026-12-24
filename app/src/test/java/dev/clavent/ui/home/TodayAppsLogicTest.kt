package dev.clavent.ui.home

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.futures.Side
import dev.clavent.health.HealthMetric
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Sport
import dev.clavent.tools.calendar.CalEvent
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppNetwork
import dev.clavent.ui.theme.CpIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** 2.0 stitch Bugün/Uygulamalar: the pure mappings behind them (fire times, chips, P&L). */
class TodayAppsLogicTest {
    private val zone: ZoneId = ZoneId.of("UTC")
    private val today: LocalDate = LocalDate.of(2026, 12, 13) // a Sunday

    private fun task(
        name: String,
        trigger: Trigger,
        enabled: Boolean = true,
        remindOnly: Boolean = false,
        prompt: String = name,
    ) = AgentTask(
        name = name,
        prompt = prompt,
        trigger = trigger,
        enabled = enabled,
        remindOnly = remindOnly,
    )

    private fun daily(time: String) = Trigger("daily", time = time)

    @Test fun fireTime_coversDailyWeeklyOnce_andNothingElse() {
        assertEquals("18:00", taskFireTime(task("a", daily("18:00")), today).toString())
        assertEquals(
            "09:30",
            taskFireTime(task("a", Trigger("weekly", time = "09:30", days = listOf(7))), today).toString(),
        )
        assertNull(taskFireTime(task("a", Trigger("weekly", time = "09:30", days = listOf(1))), today))
        assertEquals("08:15", taskFireTime(task("a", Trigger("once", at = "2026-12-13 08:15")), today).toString())
        assertNull(taskFireTime(task("a", Trigger("once", at = "2026-12-14 08:15")), today))
        assertNull(taskFireTime(task("a", Trigger("interval", time = "08:15")), today))
        assertNull(taskFireTime(task("a", daily("25:99")), today))
    }

    @Test fun eventRows_skipAllDay_sortAndCap() {
        val at = { hm: String -> LocalDateTime.parse("2026-12-13T$hm").atZone(zone).toInstant().toEpochMilli() }
        val rows =
            todayEventRows(
                listOf(
                    CalEvent("all-day", at("00:00"), at("23:59"), allDay = true, location = null),
                    CalEvent("second", at("14:30"), at("15:00"), allDay = false, location = null),
                    CalEvent("first", at("10:00"), at("10:30"), allDay = false, location = null),
                    CalEvent("third", at("16:00"), at("17:00"), allDay = false, location = null),
                    CalEvent("fourth", at("18:00"), at("19:00"), allDay = false, location = null),
                ),
                zone,
            )
        assertEquals(
            listOf("10:00" to "first", "14:30" to "second", "16:00" to "third"),
            rows.map { it.time to it.title },
        )
    }

    private fun measurement(
        metric: HealthMetric,
        value: Double,
        at: LocalDateTime,
    ) = Measurement(
        metric = metric,
        takenAt = at.atZone(zone).toInstant().toEpochMilli(),
        reading = Reading(value),
        source = "manual",
    )

    @Test fun healthChips_formatStepsSleepAndWater_inDesignOrder() {
        val now = LocalDateTime.of(2026, 12, 13, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val days =
            listOf(
                MetricDay(
                    HealthMetric.WATER,
                    null,
                    listOf(
                        measurement(HealthMetric.WATER, 750.0, LocalDateTime.of(2026, 12, 13, 9, 0)),
                        measurement(HealthMetric.WATER, 450.0, LocalDateTime.of(2026, 12, 13, 11, 0)),
                    ),
                ),
                MetricDay(
                    HealthMetric.SLEEP,
                    null,
                    listOf(measurement(HealthMetric.SLEEP, 430.0, LocalDateTime.of(2026, 12, 13, 7, 0))),
                ),
                MetricDay(
                    HealthMetric.STEPS,
                    null,
                    listOf(
                        measurement(HealthMetric.STEPS, 6_240.0, LocalDateTime.of(2026, 12, 13, 10, 0)),
                        measurement(HealthMetric.STEPS, 99_999.0, LocalDateTime.of(2026, 12, 12, 10, 0)),
                    ),
                ),
            )
        val stats =
            todayHealthStats(
                days,
                now,
                zone,
                Locale("tr"),
                TodayHealthLabels(
                    steps = "adım",
                    sleep = "uyku",
                    water = "su",
                    sleepHm = "%1\$dsa %2\$ddk",
                    waterL = "%1\$s L",
                    waterMl = "%1\$s ml",
                ),
            )
        assertEquals(
            listOf("adım" to "6.240", "uyku" to "7sa 10dk", "su" to "1,2 L"),
            stats.map { it.label to it.value },
        )
    }

    @Test fun noMeasurementIsNotAZeroHourSleep() {
        val stats = todayHealthStats(
            listOf(MetricDay(HealthMetric.SLEEP, null, emptyList())),
            1_000L, zone, Locale.US, TodayHealthLabels("steps", "sleep", "water", "", "", ""),
        )
        assertEquals(emptyList<TodayHealthStat>(), stats)
    }

    @Test fun healthChips_smallWaterStaysInMilliliters() {
        val now = LocalDateTime.of(2026, 12, 13, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val days =
            listOf(
                MetricDay(
                    HealthMetric.WATER,
                    null,
                    listOf(measurement(HealthMetric.WATER, 250.0, LocalDateTime.of(2026, 12, 13, 9, 0))),
                ),
            )
        val stats =
            todayHealthStats(
                days,
                now,
                zone,
                Locale.US,
                TodayHealthLabels("steps", "sleep", "water", "%1\$dh %2\$dm", "%1\$s L", "%1\$s ml"),
            )
        assertEquals(listOf("water" to "250 ml"), stats.map { it.label to it.value })
    }

    private fun position(
        kind: Kind = Kind.REAL,
        closedAt: Long? = null,
        unrealized: Double? = null,
        unfilled: Boolean = false,
    ) = Position(
        id = "p",
        kind = kind,
        proposalId = null,
        symbol = "BTCUSDT",
        side = Side.LONG,
        entry = 100.0,
        qty = 1.0,
        stop = 90.0,
        tp = 120.0,
        openedAt = 0,
        lastCandleTime = 0,
        closedAt = closedAt,
        unrealizedPnl = unrealized,
        unfilled = unfilled,
    )

    @Test fun futuresLine_sumsOpenRealUnrealized_withItsSign() {
        val up =
            futuresPnlLine(
                listOf(position(unrealized = 12.4), position(kind = Kind.PAPER, unrealized = 100.0)),
                Locale.US,
                { "▲ +$it USDT" },
                { "▼ $it USDT" },
            )
        assertEquals("▲ +12.40 USDT" to AreaValueTone.POSITIVE, up)
        val down =
            futuresPnlLine(
                listOf(position(unrealized = -3.5), position(closedAt = 5, unrealized = 50.0)),
                Locale.US,
                { "▲ +$it USDT" },
                { "▼ $it USDT" },
            )
        assertEquals("▼ -3.50 USDT" to AreaValueTone.NEGATIVE, down)
        assertNull(futuresPnlLine(listOf(position()), Locale.US, { it }, { it }))
        assertNull(futuresPnlLine(emptyList(), Locale.US, { it }, { it }))
    }

    private fun miniApp(
        id: String,
        name: String,
        hosts: List<String> = emptyList(),
    ) = MiniAppEntryUi(
        id,
        versions = listOf("1.0.0"),
        manifest = MiniAppManifest(id = id, name = name, version = "1.2.3", network = MiniAppNetwork(hosts)),
    )

    @Test fun miniAppFilter_matchesNameOrId_caseInsensitively() {
        val rows = listOf(miniApp("fatura-takip", "Fatura Takip"), miniApp("su-sayaci", "Su Sayacı"))
        assertEquals(rows, filterMiniApps(rows, "  ", Locale("tr")))
        assertEquals(listOf("fatura-takip"), filterMiniApps(rows, "FATURA", Locale("tr")).map { it.id })
        assertEquals(listOf("su-sayaci"), filterMiniApps(rows, "su-sa", Locale("tr")).map { it.id })
        assertTrue(filterMiniApps(rows, "yok", Locale("tr")).isEmpty())
    }

    @Test fun miniAppTile_showsManifestIconAndDescription_whenDeclared() {
        val entry =
            MiniAppEntryUi(
                "su-sayaci",
                versions = listOf("1.0.0"),
                manifest =
                    MiniAppManifest(
                        id = "su-sayaci",
                        name = "Su Sayacı",
                        version = "1.0.0",
                        description = "Günlük su hedefi",
                        icon = "droplet",
                    ),
            )
        assertEquals("Günlük su hedefi", entry.description)
        assertEquals(CpIcons.Droplet, miniAppIcon(entry.iconKey))
        assertEquals("Günlük su hedefi", miniAppDescription(entry, fallback = "Uses no phone tools"))
    }

    @Test fun miniAppTile_legacyEntryWithoutIconOrDescription_neverShowsEmpty() {
        val entry = miniApp("eski-uygulama", "Eski Uygulama")
        assertEquals("", entry.description)
        assertEquals("", entry.iconKey)
        assertNull(miniAppIcon(entry.iconKey))
        assertNull(miniAppIcon("no-such-icon"))
        assertEquals("Uses no phone tools", miniAppDescription(entry, fallback = "Uses no phone tools"))
        assertEquals("E", miniAppTileInitial(entry))
        assertTrue(miniAppDescription(entry, "fallback").isNotBlank())
    }

    @Test fun areaLine_fallsBackToTheOneLineDescription_whenNoLiveValue() {
        val sports =
            AreaEntry(
                CpIcons.Ball,
                "Sports",
                null,
                AreaValueTone.NORMAL,
                dev.clavent.ui.nav.Destination.SPORTS,
                AreaHue.AMBER,
                description = "Live scores of the leagues you follow",
            )
        assertEquals("Live scores of the leagues you follow", areaLine(sports))
        assertEquals("Live scores of the leagues you follow", areaLine(sports.copy(value = " ")))
        assertEquals("GS 2–1 FB 67'", areaLine(sports.copy(value = "GS 2–1 FB 67'")))
    }

    private fun game(
        sport: Sport = Sport.FOOTBALL,
        state: GameState = GameState.LIVE,
        homeScore: Int? = 2,
        awayScore: Int? = 1,
        clock: String = "67'",
    ) = Game(
        id = "g1",
        leagueId = "tur.1",
        sport = sport,
        start = 0,
        state = state,
        clock = clock,
        home = dev.clavent.sports.Side("gs", "Galatasaray", "GS", homeScore),
        away = dev.clavent.sports.Side("fb", "Fenerbahçe", "FB", awayScore),
    )

    @Test fun sportsRow_showsOnlyRealLiveScores_ofSwitchedOnSports() {
        val onlyFootball: (Sport) -> Boolean = { it == Sport.FOOTBALL }
        assertEquals("GS 2–1 FB 67'", sportsLiveLine(listOf(game()), onlyFootball))
        // Basketball/volleyball toggles respected: a live basketball game stays hidden when off.
        val basket = game(sport = Sport.BASKETBALL, homeScore = 80, awayScore = 76, clock = "Q3 4:12")
        assertNull(sportsLiveLine(listOf(basket), onlyFootball))
        assertEquals(
            "GS 80–76 FB Q3 4:12",
            sportsLiveLine(listOf(basket)) { it == Sport.BASKETBALL },
        )
        val volley = game(sport = Sport.VOLLEYBALL, homeScore = 2, awayScore = 1, clock = "Set 3")
        assertNull(sportsLiveLine(listOf(volley), onlyFootball))
    }

    @Test fun sportsRow_isHidden_withoutLiveMatchOrWithoutScores() {
        val all: (Sport) -> Boolean = { true }
        assertNull(sportsLiveLine(emptyList(), all))
        val pre =
            game(state = GameState.PRE, homeScore = null, awayScore = null, clock = "")
        assertNull(sportsLiveLine(listOf(pre), all))
        assertNull(sportsLiveLine(listOf(game(state = GameState.POST)), all))
        assertNull(sportsLiveLine(listOf(game(homeScore = null)), all))
        assertNull(sportsLiveLine(listOf(game(awayScore = null)), all))
        // A pre-game followed by a live one: the live one wins.
        assertEquals(
            "GS 2–1 FB 67'",
            sportsLiveLine(listOf(game(state = GameState.PRE, homeScore = null, awayScore = null), game()), all),
        )
    }

    @Test fun miniAppNetworkLine_namesTheFirstHost() {
        assertEquals("none", miniAppNetworkLine(emptyList(), "none") { c, h -> "$c:$h" })
        assertEquals(
            "2:tcmb.gov.tr",
            miniAppNetworkLine(listOf("tcmb.gov.tr", "orion.local"), "none") { c, h -> "$c:$h" },
        )
    }

    @Test fun digestCard_showsOnlyTodaysEntry_withItsSlotTitle() {
        val morning =
            dev.clavent.memory.WrittenDigestEntry.of(
                today,
                dev.clavent.memory.DigestSlot.MORNING,
                1L,
                "  Sabah metni  ",
                false,
            )
        val card = todayDigestCard(morning, today) { slot -> "title-$slot" }
        assertEquals(dev.clavent.ui.home.TodayDigestCard("title-MORNING", "Sabah metni"), card)
        assertNull(todayDigestCard(morning, today.plusDays(1)) { "title-$it" })
        assertNull(todayDigestCard(null, today) { "title-$it" })
    }

    @Test fun habitCard_decodesTheDraftPayload_andRejectsOtherCards() {
        val draft =
            dev.clavent.proactive.HabitDrafts.encode(
                dev.clavent.proactive.HabitDraftSpec("Check mail", "Open mail", "daily", "08:00"),
            )
        val card =
            dev.clavent.proactive.ProactiveCard(
                id = "habit:app:com.example.mail:2026-12-13",
                source = dev.clavent.proactive.CardSource.RULE,
                kind = "habit:app:com.example.mail",
                title = "You often open Mail around 08:00",
                body = "Mail · 5 times",
                prompt = null,
                createdAt = 1L,
                route = dev.clavent.proactive.Route.FEED,
                action = draft,
            )
        val mapped = todayHabitCard(card)
        assertEquals("habit:app:com.example.mail:2026-12-13", mapped?.cardId)
        assertEquals("app:com.example.mail", mapped?.patternKey)
        val action = dev.clavent.proactive.HabitDrafts.ACTION_PREFIX + (mapped?.draftJson ?: "")
        val spec = dev.clavent.proactive.HabitDrafts.decode(action)
        assertEquals("Check mail", spec?.name)
        assertNull(todayHabitCard(card.copy(action = "tel:+905551234567")))
        assertNull(todayHabitCard(null))
    }
}
