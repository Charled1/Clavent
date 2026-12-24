# ADR-0112: Fırsat köşesi: ajan dener, telefon ölçer, kullanıcı paylaşır

Tarih: 2026-12-23 · Durum: Dilim 1 (Bul ve çürüt) ile dilim 2 (Elle dene, defteri tut) kodlandı (2026-12-24), telefonda ve gerçek modelle denenmedi; dilim 3-6 öneri · Öneri metni: `docs/design/leap/firsat-oneri.md` · Maket: `docs/design/leap/maketler-11-firsat.html`
ADR-0106 (hedef turu), ADR-0109 (metnin özetine onay), ADR-0034 (bütçe) üzerine. `PhoneTool`, `ToolResult` ve `PolicyEngine` arayüzleri değişmez.

## Bağlam

Kullanıcı, ajanın fikir geliştirip sosyal medya yöneterek para kazanmayı denemesini istiyor; işin tamamı ajanda kalsın, ama iyi kurgulansın.
Bir model kendi fikrini kolay beğenir, başarıyı kendi ilan eder ve herkese açık bir hesapta geri alınamayan hata yapabilir. Platform kuralları ve gelir eşikleri de sık değişir.

## Karar

1. **Dört adım:** Bul, Dene, Yürüt, Defter. Aynı anda tek deneme sürer. Haftada en çok 3 fikir çıkar, hiç çıkmayabilir.
2. **Kanıt şarttır.** Fikir; isteyen, ödeyen, ulaşma yolu, en az iki karşı neden ve bedel olmadan kaydedilmez. Karşı kanıtı ayrı bir oturum arar. Telefon, kaynağın o turda açıldığını denetler.
3. **Tek sayı, baştan.** Eşik, en az görüntüleme, son gün, para ve saat sınırı "Dene"den önce yazılır; onay planın özetine verilir ve plan başlayınca değişmez. Sonuç geçti, tutmadı ya da anlaşılmadı olur.
   İlk sınav ilgiyi, ikincisi satışı ölçer. Sınır dolunca deneme gün beklemeden biter.
4. **Sayı modelden gelmez.** Platformun resmi ucundan ya da "senin sözün" işaretiyle kullanıcıdan gelir.
5. **Modelin paylaşma aracı yoktur.** Model yalnız taslak kaydeder. `opp_publish` modelin araç listesinde bulunmaz; "Paylaş" düğmesinin verdiği, metnin özetine bağlı tek kullanımlık izle çalışır ve
   `McpHandler` ile `PolicyEngine`'den geçer. Tam onay ve Otonom bu izi üretemez.
6. **Kurallar kodda** (`OpportunityRules`): turun araç listesi, günlük paylaşım tavanı, yazı denetimi, bağlantı listesi, reklam ve yapay zekâ etiketi, harcama sınırı. Takip, beğeni, doğrudan mesaj ve ödeme aracı yazılmaz.
7. **Dış metin araçlı modele gitmez.** Yorumu araçsız bir istek kapalı listeden ayırır. Yorumdan plan, hafıza, beceri ya da bağlantı açma doğmaz.
8. **Yalnız resmi bağlantı ya da kullanıcının eli.** İlk bağlantılar Telegram ve Threads. TikTok, kendi hesabına yükleyen aracı kabul etmediği için yalnız elle. Anahtarlar Keystore'dadır; `api_call` onları kullanamaz.
9. **Defter** cebe giren parayı ve kullanıcının saatleri sayılınca kalanı birlikte gösterir. Gelir yalnız bütçede eşleşen kayıtla yazılır; bilinmeyen masraf sıfır sayılmaz.
10. **Satış kapısı:** vergi sorusu cevaplanmadan satış denemesi başlamaz. Uygulama vergi tavsiyesi vermez, kaynağı ve tarihi gösterir.
11. **Durma:** üst üste üç deneme tutmazsa köşe durur ve sorar.
12. **Tavan:** haftada en çok 9 çalışma, hedeflerin günlük toplamından düşer.

## Veri

`files/opportunity/` altında Keystore ile mühürlü dosya; Room şeması değişmez. Yedeğe fikirler, planlar ve defter girer, hesap izinleri girmez; geri yüklenen köşe duraklatılmış bekler.
Günlüğe yazı, yorum ve hesap adı yazılmaz. Platform kuralları ve eşikler kaynak ve tarihle tutulur, 60 günü geçen bilgi "yeniden bakılmalı" görünür.

## Seçilmeyenler

- **Ekran otomasyonuyla paylaşım:** platform kurallarına aykırı olabilir ve onaylanan metnin aynısının çıktığı kanıtlanamaz.
- **Ajana onaylı paylaşma aracı vermek:** tam onay açıkken kart çıkmaz; yorumdan gelen bir emir paylaşıma dönüşebilir.
- **Köşeyi hedeflerin bir türü yapmak:** denemenin kilitli eşiği ve para defteri hedef kaydına sığmaz. Yalnız tur kuyruğu ortaktır.
- **Üçüncü taraf paylaşım servisi:** ek ücret ve hesap anahtarını başkasına vermek demektir.

## Sonuçlar

- Para kazanmak bu kararın ölçüsü değildir. Ölçü: onaysız paylaşım 0, sınır aşan deneme 0, her fikrin sonucu yazılı.
- Kullanıcının bir kez geliştirici hesabı kurması gerekir. Kurmazsa köşe elle paylaşımla çalışır.
- Threads ve Telegram için ağ istemcisi yazılır; yeni kütüphane gerekmez.
- Tehdit modeline üç satır eklenir: yorumdaki emir, onaylanan metnin değişmesi, hesap izninin sızması.

## Doğrulama

Dilimler ve ölçüleri öneri metninde.

- **Dilim 1:** arama ve çürütme ayrı oturumlarda koşar. Telefon alıntıyı o oturumda açılan sayfada arar; bulamazsa kanıt sayılmaz. Karşı tarafı aranmamış fikir ekranda fikir diye görünmez.
- **Dilim 2:** planın özeti (`TrialPlan.mark`) düğmeye basılan metne bağlıdır; araya giren değişiklik başlatmaz, süren plan hiçbir yoldan değişmez. Sayılar ve masraflar kullanıcıdan gelir, köşenin sayfalarında geçen süreyi telefon ölçer. Gelir bütçedeki kayda bağlıdır ve bir kez sayılır. Modelin payı fiyat bilinmediği için "bilinmiyor" yazar. `opp_draft` yalnız taslak kaydeder; paylaşma aracı yoktur.
- Beş kullanıcı kararı gelmediği için sınırlar varsayılanla başladı: deneme başına 250 ₺, ayda 500 ₺, saat 125 ₺. Deneme sınırını ajan yalnız düşürebilir, kullanıcı sayfadan değiştirir; aylık 500 ₺ sabittir.
- Dilim 3'e geçmeden önce kullanıcı elle iki gerçek deneme yapar.

 **Cihazda doğrulanmalı:** gerçek modelin kaynak açması, HyperOS'ta zamanında gönderme, iznin yenilenmesi, süreç ölünce çift gönderi olmaması.
