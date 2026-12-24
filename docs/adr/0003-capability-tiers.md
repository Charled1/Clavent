# ADR-0003: Yetenek katmanları (root → Shizuku → accessibility)

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
Cihaz şu an Shizuku ile çalışıyor; root ileride gelebilir. Xiaomi'de bootloader açmak zor, veri siler ve Play Integrity'yi
bozar (banka/borsa uygulamaları).

## Karar
- `CapabilityRouter` her araç için mevcut en güçlü yolu seçer: `RootExecutor` > `ShizukuExecutor` > `A11yExecutor` > düz API.
- Her araç desteklediği katmanları (`tiers`) bildirir. Katman yoksa araç kayıt listesinde gizlenir.
- Root'a özel araçlar (`/data/data` SQLite, kilitli ekranda eylem) ayrı gruptur, root algılanınca açılır.
- Sistem sağlığı: Shizuku bağlantısı düşerse yeniden bağlanma; `WRITE_SECURE_SETTINGS` ile kablosuz hata ayıklamayı açıp Shizuku'yu başlatma.

## Sonuçlar
+ Root'suz tam işlevsellik; root gelince ek yetenekler kod değişmeden açılır.
− Her araç için birden fazla uygulama yolu ve testi.
