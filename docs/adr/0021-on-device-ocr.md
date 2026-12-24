# ADR-0021: Cihaz üzeri OCR (ML Kit text-recognition)

Tarih: 2026-11-18 · Durum: kabul edildi

## Bağlam
Ekran araçları erişilebilirlik ağacını okur; ancak bazı uygulamalar özel çizimli arayüz kullanır (canvas, oyunlar,
WebView olmayan özel görünümler) — ağaç boş gelir. `screen_capture` + vision model bu boşluğu doldurur ama her çağrı
model kotası harcar ve yavaştır (M-4, PLAN §12; Mika deneyimi: ağacı okunmayan ekranlarda OCR varsayılan kurtarma).

## Karar
- Bağımlılık: `com.google.mlkit:text-recognition` (**paketli** varyant; Play Services gerektirmez, ~4-5 MB).
  Tamamen cihaz üzeri çalışır — okunan metin ağın dışına çıkmaz, kota harcamaz, ~100-300 ms.
- Yeni araç `screen_ocr` (READ, screen grubu, `screen` auto/user seçicisi `screen_capture` ile aynı):
  erişilebilirlik ekran görüntüsünü (arka planda sanal ekranın kendi karesi) ML Kit'e verir;
  sonuç `<untrusted source="screen">` sarmalında, satır satır ve **koordinatlı** döner
  (`metin @x,y`) — modelin `screen_tap` ile dokunabileceği noktalar hazır olur.
- `screen_read`'in yerine geçmez: ağaç doluysa o her zaman önce tercih edilir (katman önceliği, CLAUDE.md kural 4);
  `screen_ocr` ağacın yetersiz kaldığı (az eleman / hiç eleman) ekranlar içindir ve araç açıklamasında böyle yazar.

## Sonuçlar
+ Kotasız, hızlı, çevrimdışı metin okuma; koordinatlı çıktı dokunma yoluyla birleşir.
− APK ~4-5 MB büyür; yalnızca Latin alfabesi (Türkçe dahil) — Çince/Kore için ayrı paket gerekirdi (bilinçli sınır).
− ML Kit çerçevesi APK'ya native kitaplık ekler (arm64 tek ABI zaten tek).
