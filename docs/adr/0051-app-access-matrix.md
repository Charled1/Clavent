# ADR-0051: Uygulama erişim matrisi (oku / dokun / gönder + süre)

Tarih: 2026-12-07 · Durum: kabul edildi (kullanıcı onayı: tasarım turu 5, soru 3.4 "olsun"; tur 5b "süre bitince sor'a dönsün")

## Bağlam
Tasarım turu 5 Ayarlar bölümü, uygulama başına erişim istiyor: her uygulama için oku / dokun / gönder (izinli · sor ·
kapalı) ve süre (her zaman · bu oturum · 1 saat). Banka uygulamaları kilitli (hardline) görünür ve bu ekrandan açılamaz.
Bugün `PolicyEngine` uygulamaya göre yalnızca finans kuralını uyguluyor (`Hardline.isFinancialApp`, `financeExempt`).

## Karar
`PolicyEngine`'e varsayılanlı bir parametre (**arayüz değişikliği**, mevcut çağrılar değişmeden derlenir):
`appAccess: (pkg: String?, action: AppAction) -> AccessLevel` (varsayılan: her şey `ALLOW`, yani bugünkü davranış).

- Eylem sınıfı (`AppAccess.action`): ekran grubundaki READ araçları **OKU**; `screen_type` + `submit=true` **GÖNDER**;
  diğer ekran eylemleri ve `android_shell` girdi enjeksiyonu (`ScreenInput.drives`) **DOKUN**. Bir gönder düğmesine
  dokunmak DOKUN sayılır (hangi düğme olduğu politikada bilinmez).
- Uygulama: ön plandaki uygulama (`DeviceGuard.foregroundApp`, finans kuralıyla aynı kaynak).
- Seviyeler yalnızca **kısıtlar**, asla gevşetmez:
  - `ALLOW`: bugünkü kurallar aynen (hardline, finans kuralı, SENSITIVE onayı, AutoPolicy hepsi yerinde).
  - `ASK`: çağrıdan önce onay kartı, `TaskCalls.AlwaysAsk` ile (tam onay, otomatik mod ve 10 dk sessizlik atlayamaz;
    bir görevin kendi izin listesi yine karar verir). **Değişiklik (2026-12-13, ADR-0064 eki):** Tam onayda bu
    kart da çıkmaz — Tam onay yalnız para hareketlerinde kart gösterir; Sor/Otonom davranışı değişmez.
  - `OFF`: `NeedsUser` — "kullanıcı bu uygulamada X'i kapattı".
- GÖNDER için `ALLOW` sunulmaz: yazıp göndermek zaten her zaman onay ister (`AutoPolicy.NEVER_AUTO`); seçenekler sor / kapalı.
- Süre: her zaman, bu oturum (uygulama süreci yeniden başlayana kadar), 1 saat. Süre bitince o uygulamanın üç eylemi de
  `ASK` olur (kullanıcı kararı 5b).
- Kurallar cihazda `SharedPreferences` "app_access" içinde JSON; hardline listesi ve finans kuralı bu dosyadan
  etkilenmez, finans uygulamaları matriste kilitli satır olarak gösterilir.

## Sonuçlar
- Kullanıcı tek tek uygulamaları kısabilir; hiçbir ayar bugünkü korumanın altına inemez (kural 2 korunur).
- Arka plan ekranında (AgentScreen) çalışan bir uygulama için de ön plan paketine bakılır; finans kuralıyla aynı sınır.

## Reddedilen
- Tek "izinli / sor / kapalı" düğmesi: kullanıcı ayrıntılı matrisi seçti.
- `ALLOW`'un onayı atlaması: hardline/onay zincirini gevşetirdi.
