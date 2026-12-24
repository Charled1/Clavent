# ADR-0070: Cihaz üstünde performans tabanı — Macrobenchmark ertelendi

Tarih: 2026-12-14 · Durum: **kabul edildi** (ROADMAP "Performans tabanı" dilimi)

## Bağlam
Soğuk açılış, bellek, pil ve araç gecikmesi için karşılaştırılabilir bir taban gerekiyordu; bugüne
dek tek seferlik hız notları (PLAN §16: motor hazır olma 4.365 ms) dışında ölçülen bir seri yoktu.
Ölçümün kendisi de telefonda, gerçek HyperOS cihazında ve sideload akışında çalışmalı; yeni
bağımlılık = yeni ADR kuralı (CLAUDE.md 7) gereği Macrobenchmark/baseline-profile kütüphanesi ve
Gradle eklentisi bu dilimde alınmadı.

## Karar
- **Ölçüm yeri — tek JSON dosyası:** `filesDir/perf-baseline.json`, `UsageStore` deseninde
  (atomik tmp+move yazma, bozuk dosyada `.bak`'a ayırma, cihazdan çıkmayan veri). Saf mantık
  `:settings` içinde `PerfMath`/`PerfStore` (percentile, halka kırpma, şarjsız pil hesabı —
  JVM birim testli); Android okumaları `:app` içinde (`PerfBaselineAndroid`).
- **İlk ekran (2026-12-20):** Arka planda servisle başlayan sürenin karışmaması için eski
  açılış serisi hesap dışı tutulur. Yeni seri `MainActivity.onCreate` başındaki `SystemClock.elapsedRealtime()` damgası →
  `MainActivity`'nin ilk karenin ardından çalışan iç içe `postOnAnimation` işareti (motor ısıtmasının
  da beklediği aynı sinyal) + `reportFullyDrawn()`; süreç başına bir örnek, son 20 örnek saklanır,
  kart medyanı ve son değeri gösterir.
- **Bellek:** Teşhis ekranı her açılışında (ve Yenile'de) `ActivityManager.getProcessMemoryInfo`
  PSS'i; uygulama süreci + `:engine` süreci çalışıyorsa o da. Kalıcı örnek yok — ekran açılışı
  anlık görüntüdür.
- **Pil:** KeepAlive servisi çalışırken en çok 15 dakikada bir `BatteryManager` örneği; 48 saat
  saklanır. Gösterilen tüketim son 24 saatte, iki ucu da şarjsız aralıklar üzerinden %/saat
  (şarj aralıkları paya da paydaya da girmez; şarjsızken seviyesi yükselen aralık bozuk sayılır).
- **Araç gecikmesi:** Tek nokta `McpHandler.admitted` — politika onayını bekledikten sonra aracın
  kendi koşusu ölçülür — ve sonuç `latencyRecorder` kancasına raporlanır; `PhoneTool`/`ToolResult`/
  `PolicyEngine` arayüzleri değişmez. Son 200 çağrı (araçlardan bağımsız halka) saklanır; kart en
  yavaş 5 aracı p95'e göre gösterir. İptal edilmiş çağrılar kaydedilmez.
- **Arayüz:** Teşhis ekranında tek "Performans tabanı / Performance baseline" kartı (mevcut Cp/
  Stitch bileşenleri, tüm metinler tr+en `strings.xml`'de).

## Gece ölçümü (2026-12-20)

Teşhis, son tamamlanan yerel 00.00–06.00 aralığında telefonun toplam pil kaybını ve
ölçüme giren dakika sayısını gösterir. İkinci satır yalnız ekranın kapalı kaldığı
şarjsız süreleri kapsar. İki ölçüm de tüm telefona aittir. Tek bir uygulamanın payını
göstermez.

Mevcut 15 dakikalık örnekler kullanılır. Ekran açıldığında, güç bağlandığında veya
servis yeniden başladığında yeni bir ölçüm aralığı başlar. Farklı aralıklara ait
örnekler ekran kapalı hesabında eşleştirilmez. Eski kayıtlarda bu bilgi yoksa
yalnız genel gece hesabı yapılır. 30 dakikayı aşan boşluklar ve pilin yükseldiği
aralıklar sayılmaz. Her satır için en az 180 dakika geçerli ölçüm gerekir.
Ölçüm telefonu uyandırmaz. Derin uykuda yeterli veri oluşmayabilir.

## Reddedilen / ertelenen
- **Macrobenchmark + baseline profile (şimdilik):** Ayrı benchmark modülü, test APK'sı, koşu altyapısı
  ve (baseline profile için) eklenti+artifacts gerekir; tek kullanıcılı sideload telefonda tekrarlı
  cihaz koşusu otomasyonu yokken kazancı, bu dilimin JSON halkasının verdiği eğri karşılaştırmasını
  aşmıyor. Gereksinim (örn. açılış regresyonunu CI'da yakalamak) doğarsa ayrı ADR ile alınır;
  halka verisi o zaman yerini korur.
- **Room'a yazma:** Üç küçük seri için şema+migration gerekmezdi; düz JSON dosyası yeterli ve
  `UsageStore` ile aynı desende.
- **Araç başına 200 çağrı saklama:** Dosya ve her çağrıdaki yazma yükü büyürdü; genel son 200
  çağrı üzerinden araç bazlı p50/p95 bu amaç için yeterli (anlık taban, profil değil).
