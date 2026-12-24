package dev.clavent.ui

import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Stitch 46: notification-derived proactive cards become draft actions; everything else stays out. */
class DraftsMappingTest {
    private val base =
        ProactiveCard(
            id = "c1",
            source = CardSource.RULE,
            kind = Kinds.UNREAD,
            title = "Mehmet: 3 saattir bakmadın",
            body = "2 mesaj bekliyor",
            prompt = "Mehmet kişisinden gelen mesajları özetle.",
            createdAt = 1_000L,
            route = Route.FEED,
        )

    @Test fun `only actionable notification cards become drafts, in order`() {
        val drafts =
            draftActionsOf(
                listOf(
                    base.copy(id = "task-card", source = CardSource.TASK, kind = "task:t1"),
                    base.copy(id = "gone", dismissed = true),
                    base.copy(id = "quiet", prompt = null, action = null),
                    base.copy(id = "first"),
                    base.copy(
                        id = "second",
                        kind = Kinds.BILL,
                        title = "Fatura: Elektrik",
                        body = "Elektrik — son ödeme",
                    ),
                ),
            )
        assertEquals(listOf("first", "second"), drafts.map { it.id })
    }

    @Test fun `kind maps to the draft category`() {
        fun kindOf(k: String) = draftActionsOf(listOf(base.copy(kind = k))).single().kind
        assertEquals(DraftKind.MESSAGE, kindOf(Kinds.UNREAD))
        assertEquals(DraftKind.BILL, kindOf(Kinds.BILL))
        assertEquals(DraftKind.CALL, kindOf(Kinds.MISSED_CALL))
        assertEquals(DraftKind.OFFER, kindOf(Kinds.CAMPAIGN))
        assertEquals(DraftKind.BUDGET, kindOf(Kinds.MONTH_SAVING))
        assertEquals(DraftKind.FUTURES, kindOf(Kinds.REAL_BALANCE))
        assertEquals(DraftKind.OPEN, kindOf(Kinds.SPORT_TEAM))
        assertEquals(DraftKind.TASK, kindOf("task:abc"))
    }

    @Test fun `the quote is the notification excerpt, only for bill and campaign cards`() {
        val bill = draftActionsOf(listOf(base.copy(kind = Kinds.BILL, body = "  Banka — ₺1.250 harcama  "))).single()
        assertEquals("Banka — ₺1.250 harcama", bill.quote)
        val campaign = draftActionsOf(listOf(base.copy(kind = Kinds.CAMPAIGN, body = "İndirim — bugün"))).single()
        assertEquals("İndirim — bugün", campaign.quote)
        // The unread body is a synthetic count line, not notification text: never shown as a quote.
        assertNull(draftActionsOf(listOf(base.copy(kind = Kinds.UNREAD, body = "2 mesaj bekliyor"))).single().quote)
        // A sensitive bill's excerpt was already nulled by the engine: blank body, no quote.
        assertNull(draftActionsOf(listOf(base.copy(kind = Kinds.BILL, body = " "))).single().quote)
    }

    @Test fun `prompt is trimmed and a blank prompt counts as absent`() {
        val d = draftActionsOf(listOf(base.copy(prompt = "  özetle  "))).single()
        assertEquals("özetle", d.prompt)
        val callOnly =
            draftActionsOf(
                listOf(base.copy(kind = Kinds.MISSED_CALL, prompt = " ", action = "tel:+905551112233")),
            ).single()
        assertNull(callOnly.prompt)
        assertEquals("+905551112233", callOnly.callNumber)
        assertEquals(1, callOnly.actionCount)
    }

    @Test fun `the source excerpt is wrapped as untrusted and a reply key rides along`() {
        val d =
            draftActionsOf(
                listOf(base.copy(excerpt = "Yarın 10 gibi konuşalım mı?", replyKey = "k9")),
            ).single()
        assertEquals("k9", d.replyKey)
        assertTrue(d.sourceWrapped!!.startsWith("<untrusted source=\"notification\">"))
        assertTrue(d.sourceWrapped!!.contains("Yarın 10 gibi"))
        assertTrue(d.sourceWrapped!!.trimEnd().endsWith("</untrusted>"))
        // No excerpt, no wrapper: a synthetic count line is never dressed up as a source.
        assertNull(draftActionsOf(listOf(base)).single().sourceWrapped)
        // A reply key on a non-message card is not a reply draft.
        assertNull(draftActionsOf(listOf(base.copy(kind = Kinds.BILL, replyKey = "k9"))).single().replyKey)
    }

    @Test fun `a bill draft carries its reminder start and both execute calls`() {
        val now = java.time.Instant.parse("2026-12-13T10:00:00Z").toEpochMilli()
        val bill =
            draftActionsOf(
                listOf(base.copy(kind = Kinds.BILL, body = "son ödeme tarihi 20.12.2026, ₺850")),
                now,
                java.time.ZoneOffset.UTC,
            ).single()
        assertEquals("2026-12-19 09:00", bill.reminderStart)
        val (tool, args) = bill.executeCall("")!!
        assertEquals("calendar_add", tool)
        assertEquals("2026-12-19 09:00", (args["start"] as kotlinx.serialization.json.JsonPrimitive).content)

        val reply =
            draftActionsOf(listOf(base.copy(excerpt = "selam", replyKey = "k7"))).single()
        val (replyTool, replyArgs) = reply.executeCall("tamam")!!
        assertEquals("notif_reply", replyTool)
        assertEquals("k7", (replyArgs["key"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("tamam", (replyArgs["text"] as kotlinx.serialization.json.JsonPrimitive).content)

        // A prompt-only draft has no concrete call: the chat path stays its only way out.
        assertNull(draftActionsOf(listOf(base)).single().executeCall("x"))
    }

    @Test fun `only tel actions become a call-back row`() {
        val both = draftActionsOf(listOf(base.copy(action = "tel:05551112233"))).single()
        assertEquals("05551112233", both.callNumber)
        assertEquals(2, both.actionCount)
        val other = draftActionsOf(listOf(base.copy(action = "https://example.com"))).single()
        assertNull(other.callNumber)
        assertEquals(1, other.actionCount)
        // A non-tel action alone is not a draft action.
        assertEquals(
            emptyList<DraftActionView>(),
            draftActionsOf(listOf(base.copy(prompt = null, action = "https://example.com"))),
        )
    }

    @Test fun incomingTextIsNeverTheChatInstruction() {
        val draft = draftActionsOf(listOf(base.copy(excerpt = "Yarın?", replyKey = "key"))).single()
        assertEquals("Yarın?", draft.incoming)
        assertEquals(base.createdAt, draft.createdAt)
        assertNull(draftActionsOf(listOf(base)).single().incoming)
        assertNull(draft.replyFor("   "))
        assertEquals("Olur", draft.replyFor("Olur"))
        assertNull(draft.copy(replyKey = null).replyFor("Olur"))
    }
}
