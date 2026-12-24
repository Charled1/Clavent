# ADR-0069: Otomasyon alarm kalıcılığı — boot alıcısı ve tek uyandırma alarmı

Tarih: 2026-12-14 · Durum: **kabul edildi** (kendini zamanlayan ajan B5 dilimi)

## Bağlam
Yeniden başlatma (ve uygulama güncelleme) `AlarmManager` alarmlarını siler. Bugüne dek tek seferlik
hatırlatma alarmları yalnız süreç yaşarken yeniden kuruluyordu; boot alıcısı yoktu, dolayısıyla telefon
yeniden başladıktan sonra Orion açılana dek görevler ve hatırlatmalar sessizce uyuyordu.

## Karar
- **Yeni alıcı, yeni izin yok:** `AutomationBootReceiver` (`BOOT_COMPLETED` + `MY_PACKAGE_REPLACED`,
  `exported=false`) manifest'e eklenir. Gereken `RECEIVE_BOOT_COMPLETED` izni zaten ilanlıdır
  (ADR-0045, ilaç hatırlatmaları, 2026-12-05); bu dilim izin yüzeyi büyütmez.
- **Yeniden kurma:** Alıcı, etkin görev varsa `KeepAliveService.start` dener (zamanlayıcı döngüsü ve
  konektörler de böylece geri döner) ve her durumda `TaskRunner.resyncAlarms()` ile alarmları doğrudan
  yeniden kurar. Servis başlatma reddedilirse kayıt `startFailed` ile sağlık kartına düşer; alarmlar
  yine de kurulur. Etkin görev yoksa servis hiç uyandırılmaz.
- **Tek uyandırma alarmı:** Zamanlanmış görevler için en yakın gelecek uyandırma (`Schedule.nextWake`)
  tek bir `setExactAndAllowWhileIdle` alarmıyla karşılanır; alıcı `AlarmReceiver`'dır ve `stillDue`
  denetimi döngüyle yarışmayı çözer. Hatırlatma (`remindOnly` + `once`) görevleri kendi görev başına
  alarmalarını korur; tek uyandırma alarmı bunları dışlar (aynı teslimin alarm bütçesini iki kez
  yememesi için). Bütçenin o anda reddedeceği uyandırma planlanmaz (B2 deseni).
- **targetSdk 28:** Exact alarm kısıtı yok (`SCHEDULE_EXACT_ALARM` yalnız targetSdk 31+; ADR-0059).
  Doze altında `setExactAndAllowWhileIdle` penceresi geçerlidir; HyperOS'ta otomatik başlatma / pil
  kısıtlamasız / son uygulamalarda kilit adımları (ADR-0005) ayrıca gerekir — alıcı bunları tek başına
  sağlayamaz, cihaz doğrulaması B8'de yapılır.

## Reddedilen
- **WorkManager:** Eklenmez (tasarım B.10). Kalıcı kuyruk + foreground servis deseni sürer; ikinci bir
  zamanlama omurgası görev semantiğini böler.
- **Boot'ta her zaman servis başlatma:** Etkin görev yokken bile servis (phone-mcp, tarayıcı döngüleri,
  balon) uyandırmak pil ve gizlilik açısından gereksizdir.
