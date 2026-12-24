package dev.clavent.goals

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Twenty sentences as people say them. The phone's own reading of them is what stops a model that picked the wrong records. */
internal val SENTENCES =
    listOf(
        "Haziranda tatile çıkmak için 60 bin lira biriktirmek istiyorum" to MeterKind.SAVING,
        "Yeni bilgisayar için her ay kenara para koyalım" to MeterKind.SAVING,
        "I want to save 2000 for a new phone by May" to MeterKind.SAVING,
        "Dışarıda yemeğe ayda 4 bin liradan fazla harcamayayım, sınırı aşmayayım" to MeterKind.CATEGORY_LIMIT,
        "Market masrafımı kısmam lazım, takip et" to MeterKind.CATEGORY_LIMIT,
        "Keep my food spending under 4000 a month" to MeterKind.CATEGORY_LIMIT,
        "Haftada en az beş gece yedi saat uyumak istiyorum" to MeterKind.DAYS_PER_WEEK,
        "Her gün 8 bin adım atayım" to MeterKind.DAYS_PER_WEEK,
        "Günde iki litre su içmeye başlamak istiyorum" to MeterKind.DAYS_PER_WEEK,
        "Ehliyetimin süresi martta doluyor, yenilemeyi sen takip et" to MeterKind.STEPS_DONE,
        "Yüksek lisans başvurusunu ocak sonuna kadar bitirmem gerek" to MeterKind.STEPS_DONE,
        "Mayısta yeni eve taşınıyoruz, hazırlıkları sen yürüt" to MeterKind.STEPS_DONE,
        "Galerideki fotoğrafları ayıklayıp temizleyelim" to MeterKind.PHONE_LEFT,
        "Ekran görüntüleri birikti, onları yavaş yavaş silelim" to MeterKind.PHONE_LEFT,
        "Clean up my downloads over the next weeks" to MeterKind.PHONE_LEFT,
        "Galatasaray maçlarını kaçırmak istemiyorum, sen takip et" to MeterKind.SPORTS,
        "Takvime her ay annemle bir gün koyalım" to MeterKind.CALENDAR,
        "Sigarayı bırakmak istiyorum" to MeterKind.USER_WORD,
        "Haftada üç gün gitar çalışayım" to MeterKind.USER_WORD,
        "Her akşam kitap okumak istiyorum" to MeterKind.USER_WORD,
    )

/** Written after the rules and not used to tune them: here the phone may stay silent, but it may not send a goal to the wrong records. */
private val UNSEEN =
    listOf(
        "Düğün için yıl sonuna kadar 200 bin lira toplamam lazım" to MeterKind.SAVING,
        "Acil durum için birikim yapalım" to MeterKind.SAVING,
        "Araba peşinatı biriktiriyorum, göz kulak ol" to MeterKind.SAVING,
        "Kahveye verdiğim parayı azaltmak istiyorum" to MeterKind.CATEGORY_LIMIT,
        "Bu aydan itibaren giyime en fazla 2 bin lira gitsin" to MeterKind.CATEGORY_LIMIT,
        "Stop me from overspending on taxis" to MeterKind.CATEGORY_LIMIT,
        "Daha düzenli uyumak istiyorum" to MeterKind.DAYS_PER_WEEK,
        "Haftada dört gün 10.000 adımı geçmek istiyorum" to MeterKind.DAYS_PER_WEEK,
        "I want to drink more water every day" to MeterKind.DAYS_PER_WEEK,
        "Pasaportum nisanda bitiyor, yenilenmesini takip et" to MeterKind.STEPS_DONE,
        "Tezimi hazirana yetiştirmem lazım" to MeterKind.STEPS_DONE,
        "Vergi beyannamesini zamanında verelim" to MeterKind.STEPS_DONE,
        "Telefonda 6 bin foto var, bir ara temizleyelim" to MeterKind.PHONE_LEFT,
        "İndirilenler klasörünü toparla" to MeterKind.PHONE_LEFT,
        "Help me get my screenshots down to zero" to MeterKind.PHONE_LEFT,
        "Fenerbahçe'nin maç günlerini bana hatırlat" to MeterKind.SPORTS,
        "Takvimimde her hafta bir akşam boş kalsın" to MeterKind.CALENDAR,
        "Tırnak yemeyi bırakacağım" to MeterKind.USER_WORD,
        "Her sabah meditasyon yapayım" to MeterKind.USER_WORD,
        "Haftada iki kez annemi arayayım" to MeterKind.USER_WORD,
    )

class MeterFitTest {
    @Test fun `the phone reads the meter out of at least eighteen of the twenty sentences`() {
        val wrong = SENTENCES.filter { (words, kind) -> MeterFit.of(words) != kind }.map { (w, k) -> "$w: ${MeterFit.of(w)}, not $k" }
        assertTrue(wrong.joinToString("\n"), wrong.size <= 2)
    }

    @Test fun `sentences it was not written for are left open rather than read wrongly`() {
        val wrong = UNSEEN.filter { (words, kind) -> MeterFit.of(words).let { it != null && it != kind } }
        assertTrue(wrong.toString(), wrong.isEmpty())
        assertTrue(UNSEEN.count { (words, kind) -> MeterFit.of(words) == kind } >= UNSEEN.size / 2)
    }

    @Test fun `a sentence that names no record is left to the model`() {
        assertNull(MeterFit.of("Daha iyi bir insan olmak istiyorum"))
        assertNull(MeterFit.of("Bana yardım et"))
    }
}
