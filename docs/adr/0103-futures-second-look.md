# ADR-0103: Vadeli ikinci bakış: sahipsiz emir kalmaz, sınırlar ajanda, şans kanıt sayılmaz

Tarih: 2026-12-23 · Durum: kabul edildi · ADR-0024/0025/0079/0080/0082/0095/0096 üzerine · Öneri: `docs/design/leap/vadeli-oneri.md` ·
Maket: `docs/design/leap/maketler-4-vadeli.html` (onaylı)

## Bağlam

Kod incelemesi on kanıtlı hata buldu: yarım dolan emir sahipsiz kalabiliyor, denemeler şansla kazanıyor, kayıp sınırları çok geniş, büyüklük
masrafı saymıyor, sanal sonuç gerçekten iyi görünüyor. Kullanıcı maketi onayladı ve kayıp sınırları için ayrıca karar verdi (2026-12-23): sabit
sayı ve "riski artırmak için kanıt göster" kapısı olmasın, hepsi ajanın elinde olsun.

## Karar

1. **Yarım dolan emir (kanıtlı hata 1).** Zarar kesen emir konamazsa teklif `unwinding` işaretiyle PENDING kalır. Her bakış iki işi dener: kalan alışı
   geri çekmek ve eldekini yalnız pozisyon azaltan emirle satmak. Teklif ancak borsa emrin bittiğini söyleyince ve elde bir şey kalmayınca ya da
   pozisyonun zarar kesen emri olunca kapanır. İşaret kayıtta durur, uygulama kapanıp açılınca iş sürer.
2. **Kayıp sınırları ajanın ayarıdır.** Günlük zarar, toplam düşüş, işlem başına risk ve kaldıraç tavanı ADR-0079'daki yoldan iki yöne de değişir:
   gerekçe, bildirim, geçmiş, geri alma; onay kartı yok. Kullanıcı da Vadeli ayarlarından değiştirir. Ekran değeri kimin, ne zaman, neden koyduğunu yazar.
   Başlangıç değerleri %5, %15, %2 ve 10 kat; bunlar yalnız hiç ayar kaydı olmayan kurulum için geçerlidir. Kapı o an yürürlükte olan değeri uygular.
   Kodda önceden bulunan üst sınırlar ve `Hardline.kt` değişmedi.
   - **H9 toplam düşüş:** hesabın en yüksek değerinden bu kadar düşünce yeni gerçek işlem açılmaz. Yatırılan ve çekilen para kazanç ya da kayıp sayılmaz.
     Sınır genişletilince ya da hesap yükselince kendiliğinden biter.
   - **H10 zorla kapatma:** borsanın pozisyonu zorla kapatacağı tahmini fiyat, zarar kesen emirden pay bırakacak kadar uzakta olmalıdır.
   - Tavan düşünce yüksek kaldıraç kayıtta kalır ama tavandan fazlası kullanılmaz. Tavan yokken seçilmiş yüksek kaldıraç yürürlükte kalır, tavan oradan başlar.
3. **Büyüklük masrafı sayar.** İki yönün komisyonu ve kayma riske dahildir. Kapı hedefin tamamını değil, planın yolda satarak gerçekten bıraktığını sayar.
   Aynı kurulumun en az 10 işlemi varsa beklenen aralık da yazılır; aralığın tamamı zarardaysa gerçek işlem geçmez (R8c). Girişe yakın küçük eksi (riskin
   dörtte birinden az) zarar serisine girmez.
4. **Şans kanıt değildir.** Deneme yalnız aynı çıkışla yönetilen işlemlerle karşılaştırılır; aynı günün işlemleri bağımsız sayılmaz; yalnız 30, 60 ve 120.
   işlemde bakılır; güven aralığı sıfırı dışlamadan sonuç yoktur. Aynı eşik için denenen her değer hata payını paylaşır. Ders ancak bu kanıtla yasağa
   döner. Risk denemesi kaldırıldı, çünkü ölçü zaten riske bölünmüş. Bu kural uygulamanın kendi kendine yaptığı değişiklikler içindir; ajanın gerekçeyle
   yaptığı ayar değişikliği (2. madde) kanıt beklemez.
5. **Tek dolum kuralı.** Sanal işlem ve laboratuvar aynı kodu kullanır: fiyat emri atlarsa kötü fiyattan çıkılır. Sanal işlem borsanın gerçek fonlamasını
   öder ya da alır. Gerçekle fark ölçülürken hiç dolmayan sinyal de sayılır.
6. **Birlikte hareket eden işlemler tek bahistir (H11).** Son bir haftanın saatlik hareketleri ortaklığı söyler; bilinmeyen tam ortak sayılır. Aynı bahis
   işlem başına riskin iki katını geçemez: yeni işlem küçülür, yer yoksa açılmaz. Ters yöndeki işlem yer açmaz.
7. **Sekiz ekran.** Bugün, işlem, neden, Laboratuvar, birlikte, Öğrendiğim, Rapor, senin ayarın. Hepsi aynı hesabı yapan kodu kullanır; sürgüler yalnız
   gösterir, hiçbir şeyi değiştirmez. Eski kokpit kartları kaldırıldı; grafik, günlük, taramalar, stratejiler, tablolar ve tam rapor bu ekranlardan açılır.
   Acil durdurma üst çubuktan "senin ayarın" sayfasına taşındı ve iki dokunuş ister.

## Değişmeyenler

Otomatik gerçek girişi yalnız kullanıcı açar, varsayılanı kapalıdır, hiçbir araç değiştiremez. Açık işlemin zarar kesen emri gevşetilmez. Acil durdurma
otomatik girişi kapatır. Açık işlemi yönetmek onay kartı göstermez.

## Sonuçlar

- Güncelleme kayıtlı ayarları değiştirmez. Önceki sürüm varsayılan değeri kayda yazmıyordu; eski bir kayıtta (`leverageCeiling` alanı yok) eksik günlük
  sınır %25, eksik işlem başına risk %5 olarak okunur, çünkü o an yürürlükte olan buydu. Yazılı değerler aynen kalır. Yeni gelen yalnız toplam düşüş
  sınırıdır (%15) ve kaldıraç tavanı seçili kaldıracın altına inmez.
- Hiç ayar kaydı yoksa (yeni kurulum ya da hiçbir ayara dokunulmamış) başlangıç değerleri geçerlidir: %5, %15, %2 ve 10 kat.
- En az net kazanç/risk eşiği (R8b, varsayılan 2,5) hedefin tamamını bekleyen işlem için aynıdır. Yolda satan planlı işlemin kazancı artık gerçekten
  bıraktığıyla ölçülür, bu yüzden ondan eşiğin %62'si istenir (`PositionPlan.USUAL_SHARE`, varsayılanda 1,55). Alışılmış planda gereken hedef uzaklığı
  yaklaşık eskisi kadardır; daha erken satan plan bunu hedefiyle kazanmak zorundadır.
- En yüksek değer kaydı eskiyse para giriş çıkışına en çok 80 gün geriye bakılır, çünkü borsa yaklaşık üç ay saklar. Bulunan her giriş çıkış kayda hemen
  işlendiği için yalnız 80 günden uzun süre hiç bakılmamışsa eski bir para çekme düşüş gibi görünebilir.
- İşlemler masraf kadar küçülür. Uygulamanın kendi kendine ayar değiştirmesi ve ders yasaklaması belirgin biçimde seyrekleşir.
- Hesap bakışı bir istek (para giriş çıkışı), açık sanal işlemler saatte bir istek (fonlama) daha yapar.
- Room şeması değişmedi.

## Sınırlar

- Gerçek işlemde kayma ayrı kaydedilmiyor; ekran bunu tahmin etmez, masraf satırında komisyon ve fonlama görünür.
- Zorla kapatma fiyatı tahmindir, borsanın kendi hesabı değildir.
- Bir sınır dolunca ayrı bildirim gitmez; Bugün sekmesi yazar.
- Öneri tablosunun 7. (strateji sınavı) ve 9. (benzerlerden öğrenme) satırları bu karara girmedi.

## Testler

`PartialEntryTest`, `LossLimitsTest`, `FuturesSettingsTest` (eski kayıtlar), `AgentRulesTest` (dört değer iki yöne, geri alma, ajan otomatik girişi açamaz), `PlannedRiskTest`, `EvidenceTest`,
`TrialLuckTest` (aynı iki kural 1000 tohumlu denemede %5'ten az "farklı"), `OneFillRuleTest`, `ScreenMathTest`, `VadeliPagesTest`. Hepsi sahte borsayla.
