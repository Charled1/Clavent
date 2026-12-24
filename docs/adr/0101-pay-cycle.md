# ADR-0101: Bütçe: maaştan maaşa, ikinci cep ve ajanın tuttuğu sayılar

Tarih: 2026-12-23 · Durum: kabul edildi · ADR-0034 (bütçe deposu), ADR-0100 (tahmin) üzerine · Maket: `docs/design/leap/maketler-3-butce.html` (onaylı)

## Bağlam

Kullanıcı: "maaş yattı mı ppf alcam falan bunları agent tarafı iyi yönetmeli, aylık şu kadar harcarsan birikim de şu kadar kalır gibi." Eski ekran
takvim ayını sayıyor, fona giden parayı harcanmış gibi gösteriyor, taksit ve maaş gününü bilmiyordu.

## Karar

1. **Dönem maaştan maaşadır.** Maaş günü kayıtlardan bulunur, kullanıcıya sorulur, evet denmeden kullanılmaz. Maaş günü yoksa takvim ayı geçerlidir.
   Maaş gecikirse birkaç gün beklenir ve sorulur; para yatmış sayılmaz. Maaş günü ayın bir günü (1-31) ya da ay sonundan geriye sayılan
   iş günü olabilir (−1 son iş günü, −2 ondan önceki); tatil listesi değişince gün de kayar.
2. **Para piyasası fonu ikinci ceptir.** Alım ve bozdurma bakiyeyi değiştirmez, yalnız vergi sonrası kazanç ekler. Alımı ve bozdurmayı kullanıcı
   bankasında yapar; uygulama yalnız yazılanı kaydeder. Hiçbir araç fon alıp satmaz. Adı "para piyasası" demeyen fon da 45 günde iki kez
   bozdurulduysa sorulur. Bütçede cep olan fon yatırım işlemi olarak yazılamaz: bozdurma bir de gelir sayılırsa para iki kez görünür.
   Para piyasası fonlarının hiçbiri yatırım sayılmaz: Yatırım'ın listesine, toplamına, kazancına ve grafiğine girmez, nerede olduğu tek satırla
   söylenir. Tür, TEFAS'ın fiyatla verdiği fon adından okunur. Kullanıcı isterse ajan `portfolio_place_fund` ile fonu Yatırım'a alır ya da çıkarır.
3. **Plan:** "şu kadar harcarsan şu kadar kalır". Onaylanınca birikim günlük hesaptan ayrılır, fon günleri bildirimle hatırlatılır. Dönem bitince taşınmamış
   birikim dokunulmayan paraya eklenir, sonraki dönemin harçlığına karışmaz.
4. **Değişen sayılar kodda sabit değildir.** Stopaj, getiri, enflasyon, tatiller, bozdurma aralığı, fiyat ve fiyat kaynağı ajanda durur; her biri
   kaynağı ve bakıldığı günle saklanır. Eskiyen sayı için haftada en çok bir kez arka plan görevi açılır.
5. **Banka bildirimi:** yalnız tutar, yer, saat ve tür okunur; metin saklanmaz. Banka başına bir kez sorulur. Kullanıcı evet demeden bütçeye yazılmaz.
6. **Denemeler yazılmaz.** "Ne olur?", karar (peşin, taksit, bekle) ve sınır denemesi yalnız hesaptır. Hepsi kullanıcının kendi günlerinden yeniden
   örneklenir; sonuç aralık ve eksiye düşme payı olarak verilir.
7. **Fon günleri öder mi:** fonun aylık kazancı ayın kaç gününün harcamasını karşılıyor, tamamı için ne kadar gerekir; fiyat artışıyla birlikte ayrıca.
8. **Ajan** aynı hesabı `budget_outlook`, `budget_plan`, `budget_fund`, `budget_inbox` ile kullanır. Uygulamanın kendi bulduğu şeyleri kullanıcıya sorar.
9. Özet ekranındaki eski kartlar ve `BudgetInsights` kaldırıldı; geçmiş aylar Hareketler sekmesinde.

## Veri

`files/budget/money.json` (yedeğe girer): maaş günü, fon hareketleri ve fiyatları, sayılar, plan, bekleyen banka satırları. Okunamayan dosya `.bak` olarak ayrılır.
Kayıtlar Room'da kalır; şema değişmedi. Günlüğe tutar ve yer yazılmaz.

## Sınırlar

- Tahmin için en az 14 günlük harcama gerekir; kaydedilmeyen harcama yok sayılır.
- Kart borcu önceki aylardan tahmindir, "Ödendi" denince gerçek tutar sorulur.
- Fon kazancı geleceğe son 35 günün hızıyla taşınır; getiri düşerse sonuç da düşer. Yatırım tavsiyesi değildir.
