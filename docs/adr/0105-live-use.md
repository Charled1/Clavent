# ADR-0105: Canlı kullanım: konuşma ve eller ayrı yürür

Tarih: 2026-12-23 · Durum: kabul (24 Aralık 2026), 1. adım kuruldu: telefonun kendi sesi · ADR-0054 (söz kesme), ADR-0097 (seri eller), ADR-0098 üzerine · Öneri: `docs/design/leap/canli-oneri.md` ·
Maket: `docs/design/leap/maketler-6-canli.html` (onaylandı)

## Bağlam

Kullanıcı konuşurken ajanın aynı anda telefonu kullanmasını, izlemeyi ve dokununca devralmayı istiyor. Tasarımda resmi bir canlı ses API'si ile
kendi ekran motorumuz seçildi; ChatGPT hesabı üzerinden özel bağlantı reddedildi. Bugünkü sesli mod sırayla çalışıyor ve sırası bir Compose
ekranının içinde.

## Karar

1. **Servisten bağımsız çekirdek** (`:assistant`, `dev.clavent.live`). `LiveSession` tek durum makinesidir; servis `LiveProvider`, eller
   `LiveHands`, hoparlör `LivePlayer` arkasındadır. Bağdaştırıcı yalnız biçim çevirir, karar vermez.
2. **Ses ve ellerin durumu ayrıdır.** Söz kesmek işi durdurmaz. İşi durduranlar: "dur" sözü, devralma, duraklama, bitirme, "hepsini durdur".
3. **Her çağrı `McpHandler.call` yolundan geçer** (`PhoneLiveHands`): bekletme kapısı, `PolicyEngine`, onay kartı, araç, belirsiz iş kaydı.
   Oturumun kendi sohbet kimliği ve kuşağı vardır; iş kesilince kuşak ilerler, eski kart ve izin geçersiz olur. İkinci bir onay yolu yoktur.
4. **Servisin yazıya döktüğü söz kart onaylamaz.** Onay dokunuşla ya da telefondaki bugünkü sesli onayla verilir.
5. **Devralma** bütün ajanları bekletme kapısında tutar, süren çağrıyı keser (sonuç BELİRSİZ), sırayı atar. Konuşma sürer.
   Geri verince modele ekranı yeniden okuması söylenir.
6. **Bağlantı kopunca** 45 saniye denenir. Süren iş telefonda biter; sonucu saklanır ve bağlanınca verilir. Servis konuşmayı unuttuysa kısa özet
   ve bitmiş işler gider; bitmiş iş yinelenmez.
7. **Sınırlar:** süre ve ücretten önce dolan. %80'de haber. Sınırda ücretli bağlantı hemen kapanır, başlamış çağrı en çok 60 saniye sürer; onay
   bekleyen çağrı beklenmez. Fiyat bilinmiyorsa ücret "bilinmiyor"dur, sıfır değil.
8. **Önerilen servis** GPT-Live 1.1 ve işin DSH'ye devri. Çekirdek doğrudan araç çağrısını da taşır; böylece ölçüm sonucu seçimi değiştirebilir.
9. **İlk ses telefonun kendisidir** (kullanıcı, 24 Aralık: "telefonun kendi sesiyle başla"). `PhoneVoice` hem `LiveProvider` hem `LivePlayer`'dır:
   tek mikrofon ve tek hoparlör sırayla çalışır, mikrofon Clavent konuşmadığı her an açıktır. Bir istek tek çağrıdır; `ClaventHands` onu açık
   sohbetin bir turu olarak koşar, yani politika, kart, döngü koruması ve hafıza sohbetteki gibidir. GPT-Live bağdaştırıcısı ikinci adımdır.
10. **Telefonun kendi anladığı sözler:** "dur", "devral", "geri ver", "göster". Yalnız tek başına söylenince sayılır.
11. **Mikrofon yalnız `LiveService` ile** (ön plan servisi, kalıcı bildirim) başka uygulamalarda açık kalır. Ekran kapanınca, arama gelince ve
    kulaklık çıkınca kapanır; ancak kullanıcı "Sürdür" deyince açılır.
12. **Dokunuş kimin:** Android dokunuşu haber verir, sahibini söylemez. `OwnTouches` bizim dokunuş anlarımızı tutar; bunların dışındaki
    dokunuş kullanıcınındır ve telefon ona geçer. Ayardan kapatılabilir. Şerit dokunulacak yerin üstündeyse kenar değiştirir, ekran görüntüsünde
    ve kabuk komutu sürerken görünmez olur.
13. **Sesle onay sınırı:** para ve kilit parmak izi ister. `UserOnly`/`AlwaysAsk` kartları, dışa giden ekran işleri ve satın alma ya da silme
    yazan düğmeler dokunuş ister (`needsHand`). Mesaj ve arama kartı bugünkü sesli moddaki gibi sesle verilebilir. Tam onay açıksa kart hiç
    çıkmayabilir; canlı kullanım bu ayarı değiştirmez.

14. **Hız ve anlama** (telefondaki ölçüm: sözden sonra 22 ve 30 saniye sessizlik; tanıyıcı 2–4 tahmin üretiyor; kullanıcı, 24 Aralık: "işlemler ağır, tam ne dediğimi anlayamadığı da oluyor"). Canlı turlar kısa düşünür (`low`, ayardan
    kapanır). İş sürerken söylenen söz ayrı bir iş olarak sıraya girmez, süren tura katılır. Modele bilinen adımları tek seride yapması
    söylenir. 2,5 saniye sessizlikten sonra bir kez "Bakıyorum" denir; 12 saniye söz çıkmazsa o anki adım söylenir. Ses tanıyıcının en çok beş tahmini modele gider; tutar, adres ve alıcı
    tahmin edilmez, sorulur. Sessizlik beklemesi (1,5 sn) kısaltılmadı: cümleyi yarıda keserse anlama daha da bozulur.
    Günlüğe yalnız süreler yazılır: ilk adım, ilk söz, toplam.

## Gizlilik

- Yüklü uygulamaların adları konuşma sürerken telefonun ses tanıyıcısına ipucu olarak verilir (Android 13+).

- Konuşma metni, araç girdisi ve anahtar günlüğe yazılmaz; günlüğe yalnız durum adları düşer.
- Araç sonucu `<untrusted>` sarmalı bozulmadan gider; uzun sonuç kısaltılırken sarmal kapatılır. Resim ses servisine verilmez.
- Özet yalnız araç adı, kısa ad ve sonucu tutar; ekranda ne yazdığını tutmaz.

## Sonuçlar

- `:assistant`, `:voice` modülüne bağlandı ("dur" ve "tamam Clavent" için ikinci kopya olmasın diye). Dış bağımlılık yok.
- `ChatTurns.advanceAside` eklendi: canlı oturum "en son sohbet" yerine geçmeden kuşak ilerletir. `PhoneTool`, `ToolResult`, `PolicyEngine` ve
  `Hardline.kt` değişmedi.
- `ClaventApp.stopEverything` önce canlı oturumu kapatır.
- WebSocket için eldeki OkHttp yeter. WebRTC seçilirse yeni bağımlılık ve ayrı ADR gerekir.

## Kanıt ve açık kalanlar

Testler sahte konuşma, sahte sohbet ve gerçek `McpHandler`, `PolicyEngine`, `ApprovalCenter` ile koşar. Emülatörde (API 34) servis, şerit, kilitte
duraklama, sürdürme, bitirme ve özet açıldı; konuşma ve gerçek iş denenmedi. Cihazda doğrulanmalı: Türkçe tanıma, tanıyıcının her açılışta
ses çıkarıp çıkarmadığı, yankı, HyperOS'ta arka planda mikrofon, dokunuşun kime ait olduğu, gecikme. Açık: GPT-Live bağdaştırıcısı ve günlük
ücret sınırı. Banka ekranında ayrı bir yüz yok; dokunma yasağı bugünkü gibi sürer ve Clavent bunu söyler.
