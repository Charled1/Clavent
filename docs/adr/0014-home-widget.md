# ADR-0014: Ana ekran widget'ı (Glance'siz)

**Durum:** Kabul · **Tarih:** 2026-11-12

## Karar
- PLAN'daki ana ekran widget'ı klasik `AppWidgetProvider` + `RemoteViews` ile yapılır (`quick/ClaudeWidget.kt`,
  `res/layout/widget_claude.xml`). Glance eklenmez: widget canlı durum göstermez, üç kısayoldan ibarettir
  (Claude'a sor → hızlı sohbet, mikrofon → sesli soru, artı → yeni sohbet), bunun için yeni bağımlılık gerekmez.
- `updatePeriodMillis=0`: arka planda güncelleme yok, pil maliyeti yok.

## Sonra
- Canlı durum (çalışıyor / onay bekliyor / son yanıt) istenirse o zaman Glance + ayrı ADR değerlendirilir.
