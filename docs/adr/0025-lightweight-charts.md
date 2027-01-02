# ADR-0025: Vadeli grafik için Lightweight Charts

Tarih: 2026-11-26 · Durum: yerini ADR-0130 aldı.

## Bağlam
Vadeli grafik sekmesi mum, RSI/MACD, zaman dilimi, yakınlaştırma ve ajan çizimlerini göstermeli; ağ bağlantısı
kesildiğinde de çalışmalı. Sıfırdan Compose grafik yazmak kaydırma/yakınlaştırma/çizim katmanlarını ayrıca
üretme maliyeti getirir.

## Karar
- TradingView **Lightweight Charts 4.2.0**, Apache-2.0, APK varlığına gömülür.
- Build görevi `registry.npmjs.org/lightweight-charts/-/lightweight-charts-4.2.0.tgz` dosyasını indirir; tarball
  SHA256 `f509b4d65c69ccd93981dc6e12ed9a871cb637e2ea9a1d7077e0f2940dde9b9f` ile doğrular ve yalnız
  `dist/lightweight-charts.standalone.production.js` dosyasını `assets/chart/` altına çıkarır. İndirilen JS gitignore'dur.
- WebView JavaScript açık, `blockNetworkLoads = true`, `allowFileAccess = false`, `allowContentAccess = false`.
  İstek yalnız `file:///android_asset/chart/` altına izin verilir; JS→Kotlin köprüsü yoktur. Kotlin veriyi
  `evaluateJavascript("window.render(payload)")` ile gönderir.
- Grafik verisi `ChartPayload` ile mum, RSI, MACD, çizim ve pozisyon çizgilerini içerir; bakiye/anahtar alanları
  payload'a hiç girmez.

## Alternatifler
- **Tamamen Compose Canvas:** yeni bağımlılık yok, fakat etkileşimli grafik özellikleri ve bakım yükü yüksek.
- **CDN/uzak grafik:** daha küçük APK, fakat çevrimdışı çalışmayı ve veri gizliliğini bozar.

## Sonuçlar
- Grafik çevrimdışı açılır; ağ trafiği yalnız Kotlin Binance REST istemcisinden olur.
- Yeni üçüncü taraf bağımlılığı ve lisans satırı `NOTICE` dosyasına eklenmiştir.
- İndirilen varlık build ortamında üretilir; CI'ın npm registry erişimi gerekir.
