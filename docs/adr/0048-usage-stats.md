# ADR-0048: Uygulama kullanım süreleri (`usage_stats`)

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı onayı 2026-12-05)

## Bağlam
"Bugün telefonda ne kadar vakit geçirdim, en çok hangi uygulama?" sorusuna Orion cevap veremiyor. PLAN §2 P1'de
`usage_stats` var. Android'de bunun tek kapısı `UsageStatsManager` ve `PACKAGE_USAGE_STATS` özel iznidir
(çalışma zamanında istenmez; kullanıcı Ayarlar › Kullanım erişimi'nden açar). Shizuku ile `appops set` de açılabilir.

## Karar (önerilen)
- Manifest'e `android.permission.PACKAGE_USAGE_STATS` (yeni izin, bu ADR).
- Araç `usage_stats` (grup `apps`, `Risk.READ`): `range=today|yesterday|week`, `limit` (varsayılan 10). Uygulama adı,
  ön planda süre (dk), son kullanım. Sonuç `<untrusted source="usage">` içinde. İzin yoksa `NO_PERMISSION:` ve
  "Ayarlar › Kullanım erişimi'nden Orion'u aç ya da Shizuku hazırsa `permission_grant usage` ile açarım" der.
- İzin verme: Shizuku READY ise kullanıcı onayıyla `appops set dev.claudephone GET_USAGE_STATS allow`;
  değilse sistem ekranı intent'i (`ACTION_USAGE_ACCESS_SETTINGS`). Sessizce açılmaz.
- Loglara uygulama listesi yazılmaz (kural 6 kapsamında kullanım verisi kişiseldir).

## Sonuçlar
- Kademeli izin tasarım turunda (§3.7) bu izin ilk kullanımda tek cümleyle istenir.
- Ekran süresi/odak özellikleri (sabah brifingi) bu veriye dayanabilir.

## Reddedilen
- Erişilebilirlik olaylarından süre tahmini: eksik ve pil yiyor.
