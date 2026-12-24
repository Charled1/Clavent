# ADR-0117: Kabuktan betik ve dokunma döngüsü serbest

- Durum: Kabul edildi, 2026-12-24 (kullanıcı kararı). Cihazda doğrulanmalı.
- İlgili: ADR-0002, ADR-0057, ADR-0063. `d99d2e7b` ve `1541c95d` ile gelen "kabuktan dokunma" kuralını kaldırır.

## Bağlam

23 Aralık'ta eklenen kural, kabuktan yalnız tek ve anlık dokunmaya izin veriyordu; betik, yorumlayıcı, döngü ve gecikmeli komut reddediliyordu. Gerekçesi, çalışan bir betiğin sonradan öne gelen banka uygulamasına dokunabilmesiydi. Kural, hızlı ekran işlerini (örneğin kullanıcının kendi oyun botu) de engelledi; `screen_tap` model turlarıyla çalıştığı için bunlara yetişemez.

## Karar

1. Kural bütünüyle kaldırıldı: `android_shell`, `adb_shell` ve motor kabuğu betik, yorumlayıcı ve dokunma döngüsü çalıştırabilir.
2. Yerine izleme ya da ek onay konmadı. Kullanıcı bunu açıkça istedi.
3. Kalanlar: komutta görünen yasaklı programlar (reboot, uninstall, silme, kilit ayarı…), uygulamanın kendi paketi, sır okuma yasağı, Shizuku kabuğunda `$` yasağı ve kullanıcının seçtiği onay kipi. Banka uygulaması öndeyken komutunda dokunma görünen bir çağrı başlamaz.

## Sonuçlar

- Betiğin içi denetlenmez: içindeki yasaklı komut ya da sonradan açılan banka uygulamasındaki dokunma yakalanmaz.
- Çağrının süresi dolunca kabuk biter, ama betiğin başlattığı alt süreçler sürebilir; betik kendi bitişini içermelidir.
