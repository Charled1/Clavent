package dev.clavent.assistant

import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BankBillsTest {
    private var stored: String? = null

    private fun bills() = BankBills({ stored }, { stored = it })

    private val h = 3_600_000L

    @Test fun keeps_newest_per_package_within_24h() {
        val b = bills()
        b.record("com.garanti", 10 * h)
        b.record("com.garanti", 12 * h)
        b.record("com.akbank", 1 * h)
        assertEquals(listOf("com.garanti" to 12 * h), b.recent(30 * h))
    }

    @Test fun remove_drops_package() {
        val b = bills()
        b.record("com.garanti", 10 * h)
        b.remove("com.garanti")
        assertTrue(b.recent(11 * h).isEmpty())
    }

    @Test fun corrupt_json_reads_empty() {
        stored = "{bozuk"
        assertTrue(bills().recent(1).isEmpty())
    }

    // A bank bill card comes back after a restart, unless the live notification already made a card for that app.
    private val now = LocalDateTime.of(2026, 11, 14, 10, 0)
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun inputs(
        bank: List<Pair<String, Long>>,
        live: List<NotificationEntry> = emptyList(),
    ) = RuleInputs(
        now = now, notifications = live, hasTodayNotes = false, digestDoneToday = false, automationCount = 1,
        messagingPackages = emptySet(), dialerPackages = emptySet(), zone = zone, bankBills = bank,
    )

    private val t = now.minusHours(1).atZone(zone).toInstant().toEpochMilli()

    @Test fun bank_bill_becomes_card_with_package_subject() {
        val card = SuggestionRules.evaluate(inputs(listOf("com.garanti" to t))).single()
        assertEquals("bankbill:com.garanti:2026-11-14", card.id)
        assertEquals(SuggestionKind.BILL, card.kind)
        assertEquals("com.garanti", card.subject)
    }

    @Test fun live_bill_card_wins_over_bank_record() {
        val live = NotificationEntry("k", "com.garanti", "Garanti", "Son ödeme tarihi 20 Kasım", t)
        assertEquals(
            listOf("bill:com.garanti:2026-11-14"),
            SuggestionRules.evaluate(inputs(listOf("com.garanti" to t), listOf(live))).map {
                it.id
            },
        )
    }

    @Test fun is_bill_matches_rule_words() {
        assertTrue(SuggestionRules.isBill("Garanti", "Son ödeme tarihi 20 Kasım"))
        assertTrue(!SuggestionRules.isBill("Banka", "Ödemeniz başarıyla alınmıştır"))
    }

    @Test fun both_bill_card_ids_name_the_package() {
        assertEquals("com.garanti", SuggestionRules.billPackageOf("bill:com.garanti:2026-11-14"))
        assertEquals("com.garanti", SuggestionRules.billPackageOf("bankbill:com.garanti:2026-11-14"))
        assertEquals(null, SuggestionRules.billPackageOf("messages:com.whatsapp:2026-11-14"))
    }
}
