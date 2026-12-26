# ADR-0025: Ask / Autonomous çalışma modları

**Durum:** Kabul · **Tarih:** 2026-11-25

> ADR-0123 değiştirdi: Otonom modda ekranda dokunma ve yazma artık kart çıkarmaz; gönderme, ödeme ve silme çıkarır.

## Bağlam

Mika-parite kapsamında kullanıcının sohbet izinlerini tek bir görünür denetimle seçmesi gerekiyor. Mika'nın literal
“yalnız ödemede sor” anlamı bu projenin kabul edilmiş dışa dönük eylem onay kurallarıyla çelişir; ayrıca mevcut
“tam onay” modu süresiz ve çok geniştir, o yüzden otonom modun güvenli takma adı yapılamaz.

## Karar

- Varsayılan mod **Ask**'tir. Değişiklik yapan araçlar kullanıcı onayı ister.
- **Autonomous**, yalnızca mevcut `AutoPolicy` kapsamındaki güvenli salt-okuma/yazma araçlarını otomatik onaylar.
  `notif_reply`, `android_shell`, `screen_tap`, `screen_type` ve diğer `NEVER_AUTO` araçları bu modda da sorar.
- Hardline, `PolicyEngine`, görev allow-list'i ve `phone-mcp` yetki denetimleri değişmez. Görevler hiçbir kullanıcı
  modundan otomatik izin almaz.
- Ask'e geçiş süresiz “tam onay” override'ını kapatır. Tam onay yalnız Autonomous içinde ayrıca ve açıkça açılabilir.
- Mod `settings` tercihlerinde kalıcıdır; sohbet çubuğunda, composer'da ve Ayarlar'da görünür. Autonomous bir
  uyarı şeridiyle sürekli hatırlatılır ve tek dokunuşla Ask'e döndürülür.
- Eski süreli auto-approve tercihi kullanılmaz; güvenli varsayılan Ask'tir.

## Sonuçlar

Kullanıcı hızlıca güvenli bir otomasyon moduna geçebilir; para gönderme, silme, hassas işlem ve koordinat
dokunmaları yanlışlıkla onaysız çalışmaz. Mika'nın sade mod seçimi sağlanırken projenin onay sözleşmesi korunur.

## Ek (2026-12-05): motor kabuğu oto modda sormaz

Kullanıcı kararı: ajanın eli kolu bağlı kalıyordu. `dsh_bash`, `dsh_shell`, `dsh_pwsh`, `dsh_terminal_*`, `dsh_adb_shell`,
`dsh_termux_run` `AutoPolicy.NEVER_AUTO` listesinden çıktı; Otonom/30 dk oto modda onaysız çalışır. Değişmeyenler:
Hardline (`Hardline.blockedShell`) ve `EngineFilesGuard` (sır dosyaları, denetim günlüğü, motor dosyaları) onaydan önce
reddeder; Sor modunda kabuk yine sorar; Shizuku üzerinden çalışan `android_shell`, ekrana dokunma/yazma, bildirim yanıtı
ve hafıza yazma her modda sorar. Denetim satırı her çağrı için yazılmaya devam eder.
