package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

class BudgetFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val nov = YearMonth.of(2026, 11)
    private val oct = YearMonth.of(2026, 10)
    private val dir by lazy { tmp.newFolder("Bütçe") }
    private val bf by lazy { BudgetFile({ dir }) }

    private fun file(ym: YearMonth) = File(dir, "$ym.md")

    private val plan = listOf(PlanRow("Maaş", Kind.INCOME, Money.lira(45000)), PlanRow("Kira", Kind.FIXED, Money.lira(15000)))
    private val market = Entry(LocalDate.of(2026, 11, 14), Money.lira(450), Kind.VARIABLE, "Market", "Migros", "kart")

    @Test fun round_trip_plan_and_entries() {
        bf.update(nov) { it.copy(plan = plan, entries = listOf(market)) }
        val m = bf.read(nov)
        assertEquals(plan, m.plan)
        assertEquals(listOf(market), m.entries)
        assertEquals(0, m.unreadable)
        assertTrue(file(nov).readText().contains("ay: 2026-11"))
    }

    @Test fun foreign_content_preserved_on_update() {
        bf.update(nov) { it.copy(plan = plan, entries = listOf(market)) }
        val f = file(nov)
        val text =
            f.readText()
                .replace("## Kayıtlar", "> yorum: kira yüksek\n\n## Kayıtlar")
                .replace("## Notlar\n", "## Notlar\nGemini: market fazla\n") + "\n## Ek\nbaşka bir şey\n"
        f.writeText(text)
        bf.update(nov) { it.copy(entries = it.entries + market.copy(amount = 90, category = "Yemek")) }
        val after = f.readText()
        assertTrue(after.contains("> yorum: kira yüksek"))
        assertTrue(after.contains("Gemini: market fazla"))
        assertTrue(after.contains("## Ek\nbaşka bir şey"))
        assertEquals(2, bf.read(nov).entries.size)
    }

    @Test fun broken_row_skipped_and_counted() {
        bf.update(nov) { it.copy(plan = plan, entries = listOf(market)) }
        val f = file(nov)
        val broken = "| 2026-11-14 | çok | değişken | Market | | |"
        f.writeText(f.readText().replace("| 2026-11-14 | 450", "$broken\n| 2026-11-14 | 450"))
        val m = bf.read(nov)
        assertEquals(1, m.unreadable)
        assertEquals(listOf(market), m.entries)
        bf.update(nov) { it.copy(entries = it.entries + market.copy(amount = 10)) }
        assertTrue(f.readText().contains(broken))
        assertEquals(1, bf.read(nov).unreadable)
    }

    @Test fun new_month_copies_previous_plan() {
        bf.update(oct) { it.copy(plan = plan, entries = listOf(market.copy(date = LocalDate.of(2026, 10, 5)))) }
        bf.update(nov) { it.copy(entries = listOf(market)) }
        val m = bf.read(nov)
        assertEquals(plan, m.plan)
        assertEquals(listOf(market), m.entries)
    }

    @Test fun new_month_without_previous_has_empty_plan() {
        bf.update(nov) { it.copy(entries = listOf(market)) }
        assertTrue(bf.read(nov).plan.isEmpty())
        assertTrue(bf.exists(nov))
        assertFalse(bf.exists(oct))
    }

    @Test fun cell_pipes_and_newlines_flattened() {
        bf.update(nov) { it.copy(entries = listOf(market.copy(note = "a|b\nc"))) }
        assertEquals("a b c", bf.read(nov).entries.single().note)
    }

    @Test fun only_month_files_written() {
        val other = File(dir, "notlar.md").apply { writeText("dokunma") }
        bf.update(nov) { it.copy(entries = listOf(market)) }
        assertEquals("dokunma", other.readText())
        assertEquals(setOf("notlar.md", "2026-11.md"), dir.list()!!.toSet())
    }

    @Test fun missing_file_reads_empty() {
        val m = bf.read(nov)
        assertTrue(m.plan.isEmpty() && m.entries.isEmpty())
    }

    @Test fun read_new_month_uses_previous_plan_without_writing() {
        bf.update(oct) { it.copy(plan = plan) }
        assertEquals(plan, bf.read(nov).plan)
        assertFalse(bf.exists(nov))
    }

    @Test fun untouched_rows_kept_verbatim() {
        val text =
            """
            ## Plan
            | Kalem | Tür | Tutar |
            |---|---|---|
            | Maaş | gelir | 45.000 TL |

            ## Kayıtlar
            | Tarih | Tutar | Tür | Kategori | Açıklama | Ödeme | Etiket |
            |---|---|---|---|---|---|---|
            | 2026-11-14 | 1.250 TL | değişken | Market | Migros | kart | haftalık |

            ## Notlar

            """.trimIndent()
        file(nov).writeText(text)
        bf.update(nov) { it.copy(entries = it.entries + market) }
        val after = file(nov).readText()
        assertTrue(after, after.contains("| 2026-11-14 | 1.250 TL | değişken | Market | Migros | kart | haftalık |"))
        assertTrue(after, after.contains("| Tarih | Tutar | Tür | Kategori | Açıklama | Ödeme | Etiket |"))
        assertTrue(after, after.contains("| Maaş | gelir | 45.000 TL |"))
        assertEquals(2, bf.read(nov).entries.size)
    }

    @Test fun kind_parse_folds() {
        assertEquals(Kind.VARIABLE, Kind.parse("degisken"))
        assertEquals(Kind.INVEST, Kind.parse("Yatırım"))
        assertEquals(null, Kind.parse("x"))
    }

    @Test fun old_whole_lira_note_reads_as_kurus() {
        file(nov).writeText("## Kayıtlar\n| Tarih | Tutar | Tür | Kategori | Açıklama | Ödeme |\n|---|---|---|---|---|---|\n| 2026-11-14 | 12.500 TL | değişken | Market | | |\n")
        assertEquals(1_250_000L, bf.read(nov).entries.single().amount)
    }
}
