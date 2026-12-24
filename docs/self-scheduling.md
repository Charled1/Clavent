# Kendini zamanlayan ajan (B1–B8)

Tarih: 2026-12-14 · Kapsam: ajan kaynaklı görevlerin bütçesi, olay tetikleyicileri, freni ve cihaz doğrulaması.
Tasarım kaynağı: `reports/savant-2026-12-13/ekran-ve-zamanlama-tasarimi.md` bölüm B; kalıcılık kararı ADR-0069.

## Tasarım özeti

Orion (ajan) görev kurabilir (`task_create`, her zaman kartla), düzenleyebilir (`task_update`) ve kendini
uyandırabilir. B1–B5 bunu **ölçülebilir** ve **sınırlı** yaptı; B6–B8 olayı, freni ve cihaz denetimini ekler:

- **B1 Ölçüm:** `filesDir/automation/wake-ledger.json` görev başına günlük sayaç tutar (uyandırma, alarm
  teslimi ve gecikmesi, çalışma, hata, boş koşul, atlama, pil düşüşü). İçerik asla yazılmaz.
- **B2 Bütçe:** `WakeBudget`/`WakePolicy` — günlük çalışma/alarm tavanı, iki çalışma arası en az aralık,
  sessiz saat penceresi, pil tabanı (%20 altında erteleme), ekran kapalıyken izin. Atlamada görevde
  `lastSkipReason` görünür neden olarak yazılır.
- **B3 Kaynak:** her görevde `origin` (`user`/`agent`); ajan görevleri Otomasyon ekranında ayrı bölümde,
  "Ajan kurdu" rozetiyle listelenir ve varsayılan **7 gün** yaşar (`expiresAt`).
- **B4 Ayarlama:** `TuneRules` — daraltma serbest (aralığı büyüt, tavanı düşür, bitiş koy), genişletme
  onay kartı ister (tavan büyüt, aralığı kısalt, tetikleyici değiştir, bitişi uzat).
- **B5 Kalıcılık:** en yakın gelecek uyandırma için tek exact alarm (`Schedule.nextWake`) + boot alıcısı
  (`AutomationBootReceiver`) yeniden başlatmada alarmları ve servis döngüsünü geri kurar.
- **B6 Olaylar:** `event` tetikleyicisi (`eventKind` + isteğe bağlı paket/metin filtresi). Türler:
  `notification` (mevcut bildirim akışı), `app_foreground` (erişilebilirlik ön plan paketi),
  `charging` (`ACTION_POWER_CONNECTED`), `screen_on`/`screen_off` (dinamik yayın alıcısı),
  `network` (ConnectivityManager geri çağrısı, çevrimiçi kenarı). Filtre eşleşmesi saftır
  (`EventMatcher`); aynı gönderim dedup anahtarıyla (`event:<kind>:<key>:<postTime>`) bir kez çalışır.
  Ajanın kurduğu olay tetikleyicileri B4'e tabidir: `task_create` her zaman kart, `task_update`'te
  tetikleyici değişikliği genişletme sayılır ve kart ister. Yeni izin yok (`ACCESS_NETWORK_STATE`
  zaten ilanlı); WorkManager eklenmedi (ADR-0069).
- **B7 Fren + anahtar + denetim:**
  - Her ajan görevi çalışması ve her atlama, mevcut audit yoluna (`logs/audit.log`) tek satır yazar:
    `task_run id=… origin=agent trigger=… result=ok|failed|condition_unmet battery=… runs=… failures=…`,
    `task_skip id=… reason=… runs=x/y`, `task_pause … count=3`, `agent_jobs enabled=… count=…`.
    Yalnız kimlik/sayaç/kod — prompt, sonuç ve bildirim içeriği audit'e girmez.
  - **Otomatik duraklatma:** 3 ardışık hata sonrası ajan görevi kendini kapatır; kartta
    "Ard arda hatalardan sonra duraklatıldı" görünür. Elle açmak sayacı sıfırlar.
  - **Ana anahtar** ("Ajanın kendi kurduğu işler", Otomasyon ekranı): kapalıyken tüm ajan görevleri
    bir anda durur (silinmez, kartta neden görünür), `task_create` reddedilir; açılınca dururlar.
- **B8:** bu belge + aşağıdaki cihaz listesi.

## Kararlar (rulings)

1. **Bütçe kapıları yalnız `origin="agent"` görevlere uygulanır.** Kullanıcı görevleri (eski
   `tasks.json` varsayılanı `user`) asla bütçeyle gated olmaz; yalnız sayaçta izlenir. Aynı kural
   ana anahtar ve otomatik duraklatma için de geçerlidir.
2. **Ana anahtar görevleri silmez, `enabled` alanını çevirmez**: otomatik uyandırmayı ve kurulumu
   durdurur; kartlardaki tekil anahtarlar ve elle "şimdi çalıştır" kullanıcı eylemi olmaya devam eder.
3. **Elle çalıştırma bütçeden muaftır** (kullanıcının "şimdi"si), ama sayaç ve denetim onu da yazar.
4. **Koşul metni kod tarafından yorumlanmaz**; model önceki sonuca göre bakar (mevcut davranış).
   Eşiği gevşetmek `task_update` gerektirir → B4 kartı.
5. **Olay içeriği veridir, talimat değildir:** tetikleyen bildirim/olay başlığı prompt'a
   `<untrusted source="device-event">` (bildirimde mevcut `notifications` sarmalı) ile girer; otomatik
   araç zinciri kurulmaz, yazmalar yine `PolicyEngine` onayından geçer.
6. **Room şeması değişmedi.** Yeni alanlar (`Trigger.eventKind`, `AgentTask.consecutiveFailures`)
   JSON görev deposuna varsayılanlı eklendi; eski dosyalar birebir okunur.

## Doze ve HyperOS uyarıları

- `targetSdk 28` olduğundan `SCHEDULE_EXACT_ALARM` kısıtı yoktur; yine de Doze'de
  `setExactAndAllowWhileIdle` uygulama başına ~9 dakikada bir teslim edilebilir. Bunun çaresi,
  aynı pencereye düşen görevleri tek uyandırmada toplamak (`Schedule.nextWake` en yakını seçer).
- Alarm 10 dakikadan geç gelirse görev yine **bir kez** çalışır ("gecikmiş" sayılır, tekrar edilmez).
- Süreç ölürse zaman döngüsü durur; exact alarm + boot alıcısı B5'te bunu kapatır. Yeniden başlatmada
  `RUNNING` kalan iş ADR-0026 gereği otomatik tekrar edilmez.
- HyperOS: otomatik başlatma açık, pil "Kısıtlama yok", son uygulamalarda kilitli ve Shizuku ile
  `deviceidle whitelist` (ADR-0005) olmadan servis/alarm sessizce uyuyabilir. Boot alıcısı servisi
  başlatmayı dener; reddedilirse sağlık kartı bunu gösterir ama alarmlar yine kurulur (ADR-0069).
- `screen_on/off` bir manifest alıcısıyla alınamaz; çözümleyicide dinamik alıcı kullanılır
  (uygulama süreci yaşarken — foreground servis bunu sağlar).
- `app_foreground` erişilebilirlik kapalıyken olay üretmez (ön plan paketi bilinmez); görev sessizce
  bekler, hata yazılmaz. Erişilebilirliği açıp doğrulayın.
- `network` olayı yalnız **çevrimiçi kenarında** (çevrimdışı → çevrimiçi) ateşlenir; ilk kayıt anında
  zaten çevrimiçiyseniz bir kez ateşlenir.

## Cihaz doğrulama listesi (Xiaomi 14T Pro / HyperOS)

Her adımda beklenen sonuç ve bakılacak yer verilmiştir. Cihazda doğrulanmadan "bitti" sayılmaz.

1. **Kurulum:** Otomatik başlat = açık, pil = "Kısıtlama yok", son uygulamalarda kilitli.
   Shizuku bağlıysa `deviceidle whitelist` içinde Orion var mı bakın (ADR-0005).
2. **Ana anahtar:** Otomasyon → "Ajanın kendi kurduğu işler" anahtarını kapatın. Ajan görevlerinin
   kartında "Çalışmadı: Ajanın kurduğu işler kapalı" görünmeli (`logs/audit.log`'da
   `agent_jobs enabled=false`). Sohbette ajana "her sabah özet kur" dedirtin → `task_create` reddi
   ("Agent-created jobs are turned off") alınmalı. Anahtarı açın: kartlardaki damga kalkmalı.
3. **Olay tetikleyicisi (şarj):** Editörden ya da ajandan `eventKind=charging` görevi kurun
   (kartı onaylayın). Telefonu şarja takın → tek bildirim sonucu gelmeli; `wake-ledger.json` ve
   audit'de `task_run … trigger=event kind=charging` satırı olmalı. Şarjı çıkarıp aynı gönderimi
   tekrarlatmak (çıkar/tak) ikinci çalışmayı üretmeli; aynı gönderimin tekrarı üretmemeli.
4. **Olay tetikleyicisi (bildirim):** `eventKind=notification` + paket filtresi kurun; o uygulamadan
   bir bildirim gönderin → çalışmalı. Filtre dışı paketten bildirim → çalışmamalı.
5. **Olay tetikleyicisi (ekran/ağ):** `screen_off` görevinde ekranı kapatın → çalışmalı
   (bütçe `allowScreenOff=false` ise önce "Ekran kapalı" atlaması görmelisiniz — beklenen davranış).
   Uçak modunu kapatıp ağı geri açın → `network` görevi bir kez çalışmalı.
6. **Bütçe:** Ajan görevinde günlük tavanı 1'e indirin (editör). İkinci zamanında uyandırma
   "Günlük çalışma bütçesi doldu" ile atlanmalı; kullanıcı görevi aynı ayarda yine çalışmalı.
7. **Fren:** Bilerek hata veren ajan görevi kurun (örn. bozuk araç istemi). 3 çalışmadan sonra kart
   "Ard arda hatalardan sonra duraklatıldı" demeli ve görev kapanmalı; audit'de
   `task_pause … count=3` olmalı. Karttan açınca sayaç sıfırlanmalı.
8. **Doze:** Telefona 30 dk dokunmayın (ekran kapalı, şarjda değil). Zamanlı görev en fazla ~9-10 dk
   gecikmeyle **bir kez** çalışmalı; gerekirse `adb shell dumpsys deviceidle` ile durumu not edin.
9. **Yeniden başlatma:** Telefonu yeniden başlatın, Orion'u açmadan bekleyin. `AutomationBootReceiver`
   alarmları kurmalı; sıradaki zamanlı görev vaktinde çalışmalı (görev yoksa servis hiç uyanmamalı).
10. **Kuyruk doluluğu:** 200 bekleyen iş sınırı dolarsa yeni iş "kuyruk dolu" hatası vermeli;
    ajan görevleri kullanıcı görevlerinin önüne geçmemeli.

Sonuçları `reports/cihaz-test-kuyrugu.md`'ye işleyin (adım no, tarih, geçti/kaldı, gecikme notu).
