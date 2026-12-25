package dev.clavent.proactive

import dev.clavent.assistant.DismissStore
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.decision.Answer
import dev.clavent.decision.NoulAnswer
import dev.clavent.decision.Question
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class ProactiveEngineTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 11, 28)
    private val now = today.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
    private val minute = 60_000L

    private var notes = mutableListOf<NotificationEntry>()
    private var sentIds = setOf<String>()
    private val notified = mutableListOf<Pair<ProactiveCard, String>>()
    private var asked = 0
    private var urgent = 0.9
    private var enabled = true
    private var sources = ProactiveEngine.ALL_SOURCES
    private var limit = 3
    private var canPost = true
    private var apps: Set<String>? = null

    private val text =
        ProactiveText({ id, args -> "r$id:" + args.joinToString(",") })

    private fun engine(feed: ProactiveFeed = ProactiveFeed(tmp.root) { now }) =
        ProactiveEngine(
            feed = feed,
            gate =
                ProactiveGate(
                    ask = { _: String?, _: JsonObject, qs: List<Question> ->
                        asked++
                        qs.associate { q -> q.id to (if (q.id == "urgent") NoulAnswer(urgent) else NoulAnswer(0.9) as Answer) }
                    },
                    label = { it },
                ),
            text = text,
            notifier = { card, line ->
                notified += card to line
                canPost
            },
            inputs =
                ProactiveInputs(
                    notifications = { notes },
                    isPosted = { true },
                    dialers = setOf("com.miui.voip"),
                    zone = zone,
                ),
            enabled = { enabled },
            sources = { sources },
            limit = { limit },
            apps = { apps },
            quiet = { false },
            appShowing = { false },
            sent = DismissStore({ sentIds }, { sentIds = it }, { today }),
            clock = { now },
        )

    private fun unreadFrom(name: String) = NotificationEntry("k$name", "com.whatsapp", name, "Annem selam, nasılsın?", now - 200 * minute)

    @Test fun an_unchosen_app_makes_no_card_and_asks_nothing() =
        runBlocking {
            apps = setOf("org.telegram.messenger")
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(0, feed.cards.value.size)
            assertEquals(0, asked)
            apps = setOf("com.whatsapp")
            engine(feed).runLight()
            assertEquals(1, feed.cards.value.size)
        }

    @Test fun over_the_limit_card_goes_to_feed_without_notification() =
        runBlocking {
            limit = 1
            notes = mutableListOf(unreadFrom("Ali"), unreadFrom("Veli"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(1, notified.size)
            assertEquals(setOf(Route.NOTIFY, Route.FEED), feed.cards.value.map { it.route }.toSet())
        }

    @Test fun campaignPauseRequiresTwoExplicitDismissalsAndExpires() {
        val feed = ProactiveFeed(tmp.root) { now }
        for (id in listOf("first", "second", "other")) {
            feed.add(ProactiveCard(id, CardSource.RULE, Kinds.CAMPAIGN, id, "", null, now, Route.FEED))
        }
        feed.dismiss("other")
        feed.dismiss("first", explicit = true)
        assertTrue(!feed.campaignsPaused(now))
        feed.dismiss("second", explicit = true)
        val restored = ProactiveFeed(tmp.root) { now }
        assertTrue(restored.campaignsPaused(now))
        assertTrue(!restored.campaignsPaused(now + 24 * 60 * minute))
    }

    @Test fun clusteredMessagesStayVisibleWithoutAnotherBuzz() =
        runBlocking {
            notes = mutableListOf(unreadFrom("Ali"), unreadFrom("Veli"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(1, notified.size)
            assertEquals("recent", feed.cards.value.single { it.route == Route.FEED }.deliveryReason)
            assertTrue(feed.recentlyNotified(Kinds.UNREAD, now + 14 * minute))
            assertTrue(!feed.recentlyNotified(Kinds.UNREAD, now + 15 * minute))
        }

    @Test fun blockedNotificationDoesNotClaimDeliveryOrConsumeQuota() =
        runBlocking {
            canPost = false
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(Route.FEED, feed.cards.value.single().route)
            assertEquals("unavailable", feed.cards.value.single().deliveryReason)
            assertTrue(sentIds.isEmpty())
        }

    @Test fun same_candidate_twice_is_one_card_and_one_notification() =
        runBlocking {
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            val e = engine(feed)
            e.runLight()
            e.runLight()
            assertEquals(1, feed.cards.value.size)
            assertEquals(1, notified.size)
            assertEquals(1, asked)
        }

    @Test fun missed_call_card_carries_a_call_back_action_when_the_number_is_known() =
        runBlocking {
            notes = mutableListOf(NotificationEntry("m1", "com.miui.voip", "2 cevapsız arama", "+90 532 123 45 67", now - minute))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(1, feed.cards.value.size)
            assertEquals("tel:+905321234567", feed.cards.value.single().action)
        }

    @Test fun missed_call_without_a_number_has_no_action() =
        runBlocking {
            notes = mutableListOf(NotificationEntry("m2", "com.miui.voip", "Cevapsız arama", "Anne", now - minute))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertEquals(1, feed.cards.value.size)
            assertNull(feed.cards.value.single().action)
        }

    @Test fun muted_kind_makes_no_card() =
        runBlocking {
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            feed.mute(Kinds.UNREAD)
            engine(feed).runLight()
            assertTrue(feed.cards.value.isEmpty())
            assertEquals(0, asked)
        }

    @Test fun disabled_does_nothing() =
        runBlocking {
            enabled = false
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertTrue(feed.cards.value.isEmpty())
        }

    @Test fun campaigns_source_off_never_reaches_the_gate() =
        runBlocking {
            sources = ProactiveEngine.ALL_SOURCES - ProactiveEngine.SOURCE_CAMPAIGNS
            notes = mutableListOf(NotificationEntry("c", "org.telegram.messenger", "Fırsat", "%40 kupon", now - 5 * minute))
            engine().runLight()
            assertEquals(0, asked)
        }

    @Test fun task_result_becomes_a_feed_card() =
        runBlocking {
            val feed = ProactiveFeed(tmp.root) { now }
            val task = AgentTask(id = "t1", name = "Gündem", prompt = "p", trigger = Trigger("daily", time = "09:00"), deliver = AgentTask.DELIVER_FEED)
            engine(feed).onTaskResult(task, "x".repeat(900))
            val card = feed.cards.value.single()
            assertEquals(CardSource.TASK, card.source)
            assertEquals("task:t1", card.kind)
            assertEquals(Route.FEED, card.route)
            assertEquals("Gündem", card.title)
            assertTrue(notified.isEmpty())
        }

    // User 2026-12-06: the agenda card stopped mid-sentence; a task's whole answer reaches the card.
    @Test fun a_long_task_result_reaches_the_card_whole() =
        runBlocking {
            val feed = ProactiveFeed(tmp.root) { now }
            val task = AgentTask(id = "t2", name = "Gündem", prompt = "p", trigger = Trigger("daily", time = "09:00"), deliver = AgentTask.DELIVER_FEED)
            val agenda = (1..12).joinToString("\n") { "$it. Konu $it — " + "açıklama ".repeat(20) }
            engine(feed).onTaskResult(task, agenda)
            assertEquals(agenda.trim(), feed.cards.value.single().body)
        }

    @Test fun a_huge_task_result_is_cut_at_a_line_break() {
        val lines = (1..400).joinToString("\n") { "satır $it " + "x".repeat(30) }
        val body = ProactiveEngine.taskBody(lines)
        assertTrue(body.length <= 8_002)
        assertTrue(body.endsWith("\n…"))
        assertTrue(body.removeSuffix("\n…").lines().last().endsWith("x".repeat(30)))
    }

    @Test fun notification_line_has_no_content() =
        runBlocking {
            notes = mutableListOf(unreadFrom("Ali"))
            engine().runLight()
            val line = notified.single().second
            assertEquals(text.notificationLine(Kinds.UNREAD), line)
            assertFalse(line.contains("Ali"))
            assertFalse(line.contains("selam"))
        }

    /** G1 verified ORTA O-8: a sensitive app's subject (notification title) must not reach card, prompt or feed.json. */
    @Test fun finance_app_subject_never_reaches_card_or_feed_file() =
        runBlocking {
            notes =
                mutableListOf(
                    NotificationEntry(
                        "b2",
                        "com.garanti.cepsubesi",
                        "Garanti BBVA kart borcu bildirimi",
                        "Kart borcunuz 4.250 TL, son ödeme tarihi 05.12",
                        now - 5 * minute,
                    ),
                )
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            val card = feed.cards.value.single()
            assertFalse(card.title, card.title.contains("kart borcu"))
            assertFalse(card.body, card.body.contains("kart borcu"))
            assertFalse(card.prompt.orEmpty(), card.prompt.orEmpty().contains("kart borcu"))
            assertFalse(card.prompt.orEmpty(), card.prompt.orEmpty().contains("Garanti"))
            val feedText = File(tmp.root, "feed.json").readText()
            assertFalse(feedText, feedText.contains("kart borcu"))
            assertFalse(feedText, feedText.contains("4.250"))
        }

    @Test fun finance_app_bill_card_keeps_no_content() =
        runBlocking {
            notes = mutableListOf(NotificationEntry("b", "com.garanti.cepsubesi", "Garanti BBVA", "Kart borcunuz 4.250 TL, son ödeme tarihi 05.12", now - 5 * minute))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            val card = feed.cards.value.single()
            assertEquals(Kinds.BILL, card.kind)
            assertFalse(card.title.contains("4.250") || card.body.contains("4.250") || card.prompt.orEmpty().contains("4.250"))
            assertEquals(0, asked)
        }

    @Test fun notificationLimitKeepsTheAttentionDecision() =
        runBlocking {
            limit = 0
            notes = mutableListOf(unreadFrom("Ali"))
            val feed = ProactiveFeed(tmp.root) { now }
            engine(feed).runLight()
            assertTrue(feed.cards.value.single().attention)
            assertTrue(notified.isEmpty())
        }
}
