# ADR-0007: Kotlin ana dil, Rust opsiyonel

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
Rust'ın hız kazandırıp kazandırmayacağı soruldu. Toplam gecikmenin %99'undan fazlası model yanıtı (2–15 sn), Android UI
tepkisi (200–1000 ms) ve a11y ağacı okumada (20–100 ms); uygulama kodu 1–5 ms.

## Karar
- Uygulama ve `phone-mcp` Kotlin. Android API'leri (AccessibilityService, NotificationListener, overlay, FGS, Compose) Kotlin'den doğrudan.
- Claude Code resmi Node CLI olarak kalır.
- Rust yalnızca: ölçülmüş darboğaz (görüntü işleme / set-of-marks / ekran diff, vektör arama) veya proot içindeki mini uygulamalar (ör. trade botu).
  Rust modülü eklemek ayrı ADR ve önce/sonra ölçüm gerektirir.

## Sonuçlar
+ Tek dil, kolay hata ayıklama, telefonda kendini kodlama daha basit. − Gelecekte JNI köprüsü gerekebilir (sınırlı).
