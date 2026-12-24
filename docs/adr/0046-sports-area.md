# ADR-0046: Spor alanı — futbol, basketbol, voleybol; tuttuğun takım

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı kararları 2026-12-05; maketler `reports/mac-alani-maket.html`,
`reports/spor-maket-2.html`, `reports/spor-maket-3.html`, "beğendim harika ok uygulayabiliriz")

## Bağlam
Kullanıcı maçları Google'daki canlı maç kartı gibi takip etmek istiyor: kart + sekmeler, canlı şerit ve kilit ekranı,
maç merkezi tek alanda. Futbolun yanında basketbol ve voleybol; Türk ve uluslararası ligler. Herkes her sporu izlemez:
sporlar ayrı ayrı açılıp kapanır, kapalı spor hiçbir yerde görünmez.

## Karar
- **Alan adı "Spor"**, sekmeler Takip · Tümü · Puan durumu. Takip: açık sporlar, takip edilen ligler ve tuttuğun takım
  (onun maçı en üstte). Tümü: açık sporların bütün ligleri (Türkiye / Avrupa ve dünya), yıldızla takibe alma. Puan
  durumu: takip edilen liglerin tablosu, tuttuğun takım vurgulu.
- **Parametrik sporlar:** Ayarlar › Spor'da futbol, basketbol, voleybol için anahtar; ilk açılışta yalnız futbol açık.
  Kapalı spor ekranda, Orion araçlarında, bildirimde ve kilit ekranında yok sayılır; seçimler silinmez. Katalogda
  ligi (kaynağı) olmayan spor ayarlarda da görünmez: bir spor, kaynağı eklendiği dilimde gelir.
- **Tuttuğun takım** her sporun altında. Önemli anları proaktif kart (kind `sport_team`) olur ve bildirime düşer:
  futbol maça 30 dk kala, gol (atılan/yenen), kırmızı kart, maç sonu, sıra değişimi; basketbol 30 dk kala, çeyrek sonu,
  son 2 dk'da fark ≤ 5, uzatma, maç sonu, sıra değişimi; voleybol 30 dk kala, set sonu, tie-break, maç sonu, sıra
  değişimi. Kullanıcının açıkça istediği şey olduğu için proaktif bütçesini saymaz; sessiz saatlere uyar.
- **Diğer takip edilen maçlar** sporuna göre varsayılan bildirim düzeyiyle: futbol gol + maç sonu, basketbol çeyrek
  sonu + maç sonu, voleybol set sonu + maç sonu (kapalı / varsayılan / her skor). Kanal `sports`.
- **Düzeylerin anlamı (dilim 1 kararı):** "Önemli" (varsayılan) tuttuğun takımın anlarını ve izlemeye aldığın
  maçın sonucunu söyler; takip edilen liglerin bütün maçlarının gol ve sonuçları yalnız "Her olay" düzeyinde gelir.
  Bir Şampiyonlar Ligi akşamında onlarca gol bildirimi gelmesin diye. "Kapalı" takımın anlarını da susturur; izlenen
  maçın sonucu açık bir istek olduğu için yine söylenir. Bir maçın ilk okuması yalnız hatırlanır: yeniden başlatma eski
  golleri tekrar söylemez. Tuttuğun takımın kartlarını Proaktif'te susturmak kartı durdurur, bildirimi değil.
- **Kilit ekranı:** takip edilen maç canlıyken süren bildirim (tuttuğun takım önce); ayardan kapatılır.
- **Veri kaynakları (hepsi okuma, anahtarsız, hesap yok):** futbol ve basketbolda NBA/FIBA için ESPN'in resmî
  olmayan site API'si (`site.api.espn.com`); EuroLeague için `api-live.euroleague.net`; BSL için TBF sitesi; voleybolda
  TVF günlük fikstür sayfası. HTTP mevcut `HttpGet` (HttpURLConnection) ile; yeni bağımlılık yok. Resmî olmayan ve sayfa
  okuyan kaynaklar bozulabilir: o lig "şu an okunamıyor" der, uygulama çökmez. Her kaynak kendi dilimiyle bu ADR'ye
  işlenir. İlk dilim: futbol + ESPN.
- **Dilim 2, basketbol (2026-12-05):** NBA ve FIBA ESPN'den; EuroLeague ve EuroCup EuroLeague API'sinden
  (`api-live.euroleague.net` sezon listesi + puan durumu + kulüpler, `live.euroleague.net/api/Header` canlı çeyrek ve
  süre). Sezon listesi 10 dakika tutulur (gzip ile ~50 KB); başlamış ve "oynandı" işaretlenmemiş maç için canlı başlık
  sorulur. **BSL yok:** TBF ve ligin siteleri Cloudflare bot denetiminin arkasında; bu denetim aşılmaz. Türk takımları
  EuroLeague (Fenerbahçe, Anadolu Efes, Beşiktaş) ve EuroCup (Türk Telekom, Tofaş, Bahçeşehir) üzerinden izlenir.
  Açık bir BSL kaynağı bulunursa kendi dilimiyle eklenir. Takımın anları: 30 dk kala, her çeyrek sonu (iki okuma arasında
  kaçan çeyrek de söylenir, yalnız sonuncusu), 4. çeyrek ya da uzatmada son 2 dakikada fark 5 ya da azsa bir kez,
  her uzatma, maç sonu, sıra değişimi. Lig seçimi artık spor başına saklanır (eski tek liste futbola sayılır), böylece
  basketbol açılınca EuroLeague kendiliğinden takip edilir. NBA puan durumu iki konferans ayrı gösterilir.
- **Dilim 3, voleybol (2026-12-05):** Efeler ve Sultanlar TVF'den. Sayfalar verisini Livewire `wire:snapshot`
  içinde JSON olarak taşır: `tvf.org.tr/gunluk-fikstur` bugünün maçlarını set skorlarıyla, canlı/bitti/ertelendi
  bayraklarıyla verir (dakikada bir, bütün ligler için tek okuma); `tvf.org.tr/lig/<lig>` puan durumunu verir. TVF
  iki sayfada ortak bir takım kodu vermediği için takım katlanmış adıyla tanınır (iki sayfa adı aynı yazar). **Yalnız
  bugün:** başka gün için TVF liste vermez; ekranda not, araçlarda açık hata döner. Ertelenen maç gösterilmez. Takımın
  anları: 30 dk kala, her set sonu (kaçan da, yalnız sonuncusu), tie-break (5. set), maç sonu, sıra değişimi. Set sayısı
  iki takımın aldığı setlerin toplamıyla anlaşılır. Efeler/Sultanlar dışı ligler ve CEV kupaları bu dilimde yok;
  volleystation ve volleyballworld Cloudflare arkasında (aşılmaz).
- **Araçlar** (grup `sports`): `sports_today`, `sports_live`, `sports_match`, `sports_standings`, `sports_team`,
  `sports_search` (READ; dış veri `<untrusted source="sports">`), `sports_settings` (READ), `sports_set` ve
  `sports_watch` (WRITE; değişiklik kullanıcıya söylenir). Kapalı spor araçlarda da yok sayılır; Orion sormadan açmaz.
- **Saklama:** ayarlar SharedPreferences'ta (`sports`); maç verisi bellekte kısa önbellek (canlıda 60 sn, diğer 10 dk).
  Kişisel veri dışarı gitmez: isteklerde yalnız lig ve tarih var.

## Sonuçlar
- ESPN resmî değil; şartları değişebilir. Sık istek atılmaz: canlı takip edilen maç varken 2 dakikada bir, maç
  yaklaşırken 10 dakikada bir, diğer zaman 30 dakikada bir.
- Türkiye'deki yayın kanalını ESPN vermez; kanal yalnız kaynakta varsa gösterilir.
