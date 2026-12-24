# ADR-0005: Arka planda yaşama (HyperOS)

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
Ekran kapalıyken proot görevleri, bildirim dinleyici ve wake word çalışmaya devam etmeli. HyperOS PowerKeeper ve Android'in
phantom process killer'ı alt süreçleri öldürür.

## Karar
- `KeepAliveService`: foreground service, tip `specialUse` (+ ses için `microphone`), sürekli bildirim. `dataSync` kullanılmaz (Android 15'te 6 saat limiti).
- Görev süresince `PARTIAL_WAKE_LOCK`; boştayken bırakılır.
- Shizuku ile tek seferlik:
  ```
  settings put global settings_enable_monitor_phantom_procs false
  device_config set_sync_disabled_for_tests persistent
  device_config put activity_manager max_phantom_processes 2147483647
  dumpsys deviceidle whitelist +<paket>
  ```
- Kurulum sihirbazı: otomatik başlatma, pil "Kısıtlama yok", son uygulamalarda kilit, "USB hata ayıklama (Güvenlik ayarları)", pil optimizasyonu muafiyeti.
- Watchdog: proot süreci/MCP sunucusu/NotificationListener sağlık kontrolü, düşeni yeniden başlatır, olayı audit log'a yazar.
- NotificationListener: gelen bildirim önce Room'a yazılır; `onListenerDisconnected` → `requestRebind`; yeniden bağlanınca `getActiveNotifications()` ile boşluk taranır.

## Sonuçlar
+ Ekran kapalıyken uzun görevler. − Pil tüketimi artar; sesli mod ve wake lock kullanıcı ayarıyla kısılabilir.
