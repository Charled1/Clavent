package dev.clavent.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 2026-11-28-proactive-design §5.4 truth table, one row per test line. */
class ProactiveRulesTest {
    private fun j(
        urgent: Double? = 0.5,
        valuable: Double? = 0.5,
        billDue: Double? = null,
        ad: Double? = null,
    ) = Judgement(urgent, valuable, billDue, ad)

    private fun route(
        kind: String,
        j: Judgement?,
        task: Boolean = false,
    ) = ProactiveRules.decide(kind, j, task).route

    @Test fun not_valuable_drops() = assertEquals(Route.DROP, route(Kinds.UNREAD, j(valuable = 0.2)))

    @Test fun real_bill_is_recorded_and_routed_by_urgency() {
        val urgent = ProactiveRules.decide(Kinds.BILL, j(urgent = 0.8, billDue = 0.8, ad = 0.1), false)
        assertEquals(Route.NOTIFY, urgent.route)
        assertTrue(urgent.recordBill)
        val calm = ProactiveRules.decide(Kinds.BILL, j(urgent = 0.5, billDue = 0.8, ad = 0.1), false)
        assertEquals(Route.FEED, calm.route)
        assertTrue(calm.recordBill)
    }

    @Test fun bill_that_is_an_ad_becomes_a_campaign() {
        val v = ProactiveRules.decide(Kinds.BILL, j(valuable = 0.8, billDue = 0.4, ad = 0.8), false)
        assertEquals(Kinds.CAMPAIGN, v.kind)
        assertFalse(v.recordBill)
        assertEquals(Route.FEED, v.route)
    }

    @Test fun unsure_bill_drops() {
        val v = ProactiveRules.decide(Kinds.BILL, j(billDue = 0.5, ad = 0.5), false)
        assertEquals(Route.DROP, v.route)
        assertFalse(v.recordBill)
    }

    @Test fun valuable_campaign_feeds_and_urgent_one_notifies() {
        assertEquals(Route.FEED, route(Kinds.CAMPAIGN, j(valuable = 0.8, urgent = 0.5, ad = 0.9)))
        assertEquals(Route.NOTIFY, route(Kinds.CAMPAIGN, j(valuable = 0.8, urgent = 0.8, ad = 0.9)))
    }

    @Test fun unsure_campaign_drops() = assertEquals(Route.DROP, route(Kinds.CAMPAIGN, j(valuable = 0.5)))

    @Test fun other_kinds_notify_only_when_urgent() {
        assertEquals(Route.NOTIFY, route(Kinds.UNREAD, j(urgent = 0.8)))
        assertEquals(Route.FEED, route(Kinds.UNREAD, j(urgent = 0.5)))
        assertEquals(Route.FEED, route(Kinds.MONTH_SAVING, j(urgent = 0.1, valuable = 0.6)))
    }

    @Test fun rules_when_no_judgement() {
        assertEquals(Route.NOTIFY, route(Kinds.MISSED_CALL, null))
        val bill = ProactiveRules.decide(Kinds.BILL, null, false)
        assertEquals(Route.NOTIFY, bill.route)
        assertTrue(bill.recordBill)
        assertEquals(Route.DROP, route(Kinds.CAMPAIGN, null))
        assertEquals(Route.FEED, route(Kinds.MONTH_SAVING, null))
        assertEquals(Route.FEED, route(Kinds.UNREAD, null))
    }

    @Test fun task_cards_feed_without_judgement() = assertEquals(Route.FEED, route("task:abc", null, task = true))
}
