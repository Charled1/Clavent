package dev.clavent.memory

import dev.clavent.tools.notify.NotificationEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class NotificationLogTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant()

    private fun log() = NotificationLog({ tmp.root }, { zone })

    private fun entry(
        pkg: String,
        title: String,
        text: String,
        time: String,
    ) = NotificationEntry(key = "k$time", packageName = pkg, title = title, text = text, postTime = at(time).toEpochMilli())

    @Test fun append_then_recent_round_trips_with_package() {
        val l = log()
        assertTrue(l.append(entry("com.enerjisa", "Enerjisa — 412 TL · son", "<!-- x --> gün\nikinci", "2026-11-14T09:00"), "Enerjisa"))
        val back = l.recent(at("2026-11-14T10:00")).single()
        assertEquals("com.enerjisa", back.packageName)
        assertFalse(back.text.contains("\n"))
        assertTrue(back.text.contains("gün ikinci"))
        assertTrue(back.title.startsWith("Enerjisa"))
        assertEquals(at("2026-11-14T09:00").toEpochMilli(), back.postTime)
    }

    @Test fun recent_spans_midnight_24h() {
        val l = log()
        l.append(entry("com.a", "dün", "gece", "2026-11-13T23:30"), "A")
        l.append(entry("com.b", "eski", "metin", "2026-11-12T12:00"), "B")
        assertEquals(listOf("com.a"), l.recent(at("2026-11-14T10:00")).map { it.packageName })
    }

    @Test fun header_written_once_per_day() {
        val l = log()
        l.append(entry("com.a", "t", "1", "2026-11-14T09:00"), "A")
        l.append(entry("com.a", "t", "2", "2026-11-14T09:05"), "A")
        val body = File(tmp.root, "2026-11-14.md").readText()
        assertEquals(1, Regex("tags: \\[claude-phone/bildirim]").findAll(body).count())
    }

    @Test fun line_capped_at_300_chars() {
        val l = log()
        l.append(entry("com.a", "t", "x".repeat(1000), "2026-11-14T09:00"), "A")
        val line = File(tmp.root, "2026-11-14.md").readLines().first { it.startsWith("- ") }
        assertTrue(line.substringBefore(" <!-- pkg:").length <= 300)
    }

    @Test fun allowed_blocks_finance_excluded_and_own() {
        assertFalse(NotificationLog.allowed("com.garanti.cepsubesi", "Garanti BBVA", "dev.clavent", emptySet()))
        assertFalse(NotificationLog.allowed("com.x", "X", "dev.clavent", setOf("com.x")))
        assertFalse(NotificationLog.allowed("dev.clavent", "Claude", "dev.clavent", emptySet()))
        assertTrue(NotificationLog.allowed("com.whatsapp", "WhatsApp", "dev.clavent", emptySet()))
    }

    @Test fun prune_only_touches_dated_files() {
        val l = log()
        l.append(entry("com.a", "t", "1", "2026-10-01T09:00"), "A")
        File(tmp.root, "notlar.md").writeText("benim")
        assertEquals(1, l.prune(7, LocalDate.of(2026, 11, 14)))
        assertTrue(File(tmp.root, "notlar.md").exists())
    }

    @Test fun catch_up_entries_are_not_logged_again() {
        assertTrue(NotificationLog.isCatchUp(postTime = 1_000, startedAt = 60_000))
        assertFalse(NotificationLog.isCatchUp(postTime = 70_000, startedAt = 60_000))
    }

    @Test fun financial_content_kept_out_of_vault() {
        val sms = "com.google.android.apps.messaging"
        assertTrue(NotificationLog.sensitive(sms, "Mesajlar", "Garanti BBVA", "1.250 TL işleminiz için"))
        assertTrue(NotificationLog.sensitive(sms, "Mesajlar", "4545", "Doğrulama kodunuz 123456"))
        assertTrue(NotificationLog.sensitive(sms, "Mesajlar", "Enerjisa", "Son ödeme tarihi 20 Kasım"))
        assertFalse(NotificationLog.sensitive("com.whatsapp", "WhatsApp", "Annem", "Akşama geliyor musun?"))
    }

    @Test fun finance_is_judged_by_sender_app_not_a_title_word() {
        // A Telegram channel named like a bank offer is not a finance app; a bank SMS sender still is.
        assertFalse(NotificationLog.sensitive("org.telegram.messenger", "Telegram", "Ödeme fırsatı", "Bu hafta büyük kampanya"))
        assertFalse(NotificationLog.sensitive("com.whatsapp", "WhatsApp", "Banka grubu", "Yarın görüşelim"))
        assertTrue(NotificationLog.sensitive("com.google.android.apps.messaging", "Mesajlar", "Ziraat Bankası", "Bilgilendirme"))
        assertTrue(NotificationLog.sensitive("com.ziraat.ziraatmobil", "Ziraat Mobil", "Bilgi", "Merhaba"))
        assertTrue(NotificationLog.sensitive("com.whatsapp", "WhatsApp", "Ali", "Doğrulama kodun: 482913"))
    }
}
