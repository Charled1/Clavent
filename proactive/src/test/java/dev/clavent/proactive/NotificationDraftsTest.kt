package dev.clavent.proactive

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Stitch 46: a notification that implies an action becomes a reviewable draft; anything else becomes nothing. */
class NotificationDraftsTest {
    private val zone = ZoneOffset.UTC
    private val now: Long = Instant.parse("2026-12-13T10:00:00Z").toEpochMilli()

    private fun entry(
        pkg: String,
        title: String,
        text: String,
        replyable: Boolean = false,
        at: Long = now - 3_600_000L,
    ) = NotificationEntry("k1", pkg, title, text, at, replyable)

    @Test fun `a replyable message from a messaging app becomes a reply draft`() {
        val d =
            NotificationDrafts.fromNotification(
                entry("com.whatsapp", "Mehmet", "Yarın 10 gibi konuşalım mı?", replyable = true),
                now,
                zone,
            )
        assertEquals(NotificationDraftKind.REPLY, d!!.kind)
        assertEquals("notif_reply", d.tool)
        assertEquals("k1", d.replyKey)
        assertTrue(d.sourceWrapped().startsWith("<untrusted source=\"notification\">"))
        assertTrue(d.sourceWrapped().contains("Yarın 10 gibi"))
        assertTrue(d.sourceWrapped().trimEnd().endsWith("</untrusted>"))
    }

    @Test fun `the same text without a reply action is not a reply draft`() {
        assertNull(
            NotificationDrafts.fromNotification(
                entry("com.whatsapp", "Mehmet", "Yarın konuşalım mı?", replyable = false),
                now,
                zone,
            ),
        )
    }

    @Test fun `a bill with a due date becomes a reminder draft for 09_00 the day before`() {
        val d =
            NotificationDrafts.fromNotification(
                entry("com.operator", "Fatura", "Elektrik faturanız: son ödeme tarihi 20.12.2026, ₺850"),
                now,
                zone,
            )
        assertEquals(NotificationDraftKind.BILL_REMINDER, d!!.kind)
        assertEquals("calendar_add", d.tool)
        assertEquals("2026-12-19 09:00", d.reminderStart)
    }

    @Test fun `a bill due today reminds today at 09_00 instead of yesterday`() {
        val d =
            NotificationDrafts.fromNotification(
                entry("com.operator", "Fatura", "son ödeme tarihi 13.12.2026 olan faturanız"),
                now,
                zone,
            )
        assertEquals("2026-12-13 09:00", d!!.reminderStart)
    }

    @Test fun `irrrelevant notifications become no draft`() {
        // A payment already made is not a bill to remind about.
        assertNull(
            NotificationDrafts.fromNotification(
                entry("com.bank", "Banka", "Ödemeniz alındı, teşekkürler"),
                now,
                zone,
            ),
        )
        // A campaign is decided by the model gate on the card path; the local builder stays silent.
        assertNull(
            NotificationDrafts.fromNotification(
                entry("com.shop", "İndirim", "%50 indirim bugün son gün, kupon: X"),
                now,
                zone,
            ),
        )
        // Social/sports chatter implies no action.
        assertNull(
            NotificationDrafts.fromNotification(
                entry("com.instagram.android", "Spor", "Maç başladı, canlı izle"),
                now,
                zone,
            ),
        )
        // A bill with no parseable due date has no concrete reminder to draft.
        assertNull(
            NotificationDrafts.fromNotification(
                entry("com.operator", "Fatura", "Yeni faturanız hazır, detay için uygulamaya bakın"),
                now,
                zone,
            ),
        )
    }

    @Test fun `dueDateOf reads dotted, slashed and ISO dates after the due words`() {
        val today = LocalDate.of(2026, 12, 13)
        assertEquals(LocalDate.of(2026, 12, 20), NotificationDrafts.dueDateOf("son ödeme tarihi 20.12.2026", today))
        assertEquals(LocalDate.of(2027, 1, 5), NotificationDrafts.dueDateOf("Son ödeme: 05/01", today))
        assertEquals(LocalDate.of(2026, 12, 31), NotificationDrafts.dueDateOf("payment due 2026-12-31", today))
        assertNull(NotificationDrafts.dueDateOf("faturanız hazır", today))
    }

    @Test fun `executing a reply goes through the given dispatch with key and text`() =
        runBlocking {
            val d =
                NotificationDrafts.fromNotification(
                    entry("org.telegram.messenger", "Ayşe", "Toplantı yarın mı?", replyable = true),
                    now,
                    zone,
                )!!
            var seenTool: String? = null
            var seenArgs: kotlinx.serialization.json.JsonObject? = null
            val r =
                d.execute("Evet, yarın 10'da") { tool, args ->
                    seenTool = tool
                    seenArgs = args
                    dev.clavent.mcp.ToolResult("sent", Effect.CHANGED)
                }
            assertEquals(Effect.CHANGED, r.effect)
            assertEquals("notif_reply", seenTool)
            assertEquals("k1", (seenArgs!!["key"] as JsonPrimitive).content)
            assertEquals("Evet, yarın 10'da", (seenArgs!!["text"] as JsonPrimitive).content)
        }

    @Test fun `executing a reply with blank text never reaches the dispatch`() =
        runBlocking {
            val d =
                NotificationDrafts.fromNotification(
                    entry("com.whatsapp", "Mehmet", "selam", replyable = true),
                    now,
                    zone,
                )!!
            var called = false
            val dispatch: suspend (String, JsonObject) -> ToolResult = { _, _ ->
                called = true
                ToolResult("sent", Effect.CHANGED)
            }
            val r = d.execute("  ", dispatch)
            assertEquals(Effect.FAILED, r.effect)
            assertTrue(r.text.startsWith("INVALID_ARGUMENT"))
            assertEquals(false, called)
        }

    @Test fun `executing a reminder builds a calendar_add start the day before due`() =
        runBlocking {
            val d =
                NotificationDrafts.fromNotification(
                    entry("com.operator", "Elektrik faturası", "son ödeme tarihi 20.12.2026"),
                    now,
                    zone,
                )!!
            var seenArgs: kotlinx.serialization.json.JsonObject? = null
            d.execute("") { _, args ->
                seenArgs = args
                dev.clavent.mcp.ToolResult("added", Effect.CHANGED)
            }
            assertEquals("2026-12-19 09:00", (seenArgs!!["start"] as JsonPrimitive).content)
            assertTrue(seenArgs!!["title"]!!.toString().contains("Elektrik"))
        }

    @Test fun `the unread detector carries the latest replyable key and text`() {
        val old =
            NotificationEntry(
                "k-old",
                "com.whatsapp",
                "Mehmet",
                "eski mesaj",
                now - 4 * 3_600_000L,
                replyable = true,
            )
        val fresh =
            NotificationEntry(
                "k-new",
                "com.whatsapp",
                "Mehmet",
                "yeni mesaj",
                now - 3 * 3_600_000L,
                replyable = true,
            )
        val candidates = Detectors.unread(listOf(old, fresh), { true }, now, LocalDate.of(2026, 12, 13))
        assertEquals(1, candidates.size)
        assertEquals("k-new", candidates[0].replyKey)
        assertEquals("yeni mesaj", candidates[0].excerpt)
    }
}
