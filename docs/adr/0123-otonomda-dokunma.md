# ADR-0123: Otonom modda ekranda dokunma ve yazma sormaz

**Durum:** Kabul · **Tarih:** 2026-12-26 · ADR-0025 ve ADR-0065'in ilgili satırlarını değiştirir

## Bağlam
Otonom modda her `screen_do`, `screen_tap` ve `screen_type` kart çıkarıyordu. Kullanıcı: "otonom modda screen_do sürekli
soruyor". Her adımda onay isteyen bir mod otonom değildir; kullanıcı ya kartlara bakmadan basar ya da işi bırakır.

## Karar
- Üç araç `AutoPolicy.AUTO_OK` listesine geçer: Otonom'da kart çıkarmaz. **Sor** modu değişmez.
- Gönderen, ödeyen, silen dokunuş (`ScreenTapPolicy`) ve gönderen Enter ayrı bir sorudur (`TaskCalls.Outward`); Otonom bunu
  yanıtlayamaz, kart yine çıkar.
- Banka ve finans uygulamalarındaki engel, uygulama bazında "Sor/Kapalı" kuralları, kilit ve hardline aynen kalır.
- `android_shell`, bildirim yanıtı, hafızaya yazma ve kalıcı kod kuran araçlar Otonom'da da sorar.

## Sonuç
Yanlış uygulamada yanlış bir düğmeye dokunma olasılığı artar. Karşılığında geri dönüşü olmayan üç iş (gönderme, para, silme)
hâlâ kullanıcının elindedir ve her adım denetim günlüğüne yazılır.
