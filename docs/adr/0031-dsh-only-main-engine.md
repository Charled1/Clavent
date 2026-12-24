# ADR-0031: Yalnız gömülü DSH ana motoru

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

Kullanıcı Claude Code, OpenCode ve Ubuntu/proot için ayrı login/kurulum kanallarını istemiyor. Bu kanallar ana
akışı gereksiz karmaşık hale getiriyor; gömülü DSH zaten Ubuntu olmadan çalışıyor.

## Karar

- Kullanıcıya seçilebilir tek motor **gömülü DSH**'dir. `AppSettings.ENGINES` yalnız DSH içerir; eski tercihler
  başlangıçta DSH'ye taşınır.
- Ana ekran, Ayarlar ve hızlı sohbet Ubuntu/proot kurulumu, Claude/OpenCode login'u veya terminal girişi istemez.
- Linux add-on, terminal ve dış ajan kurulumu ana ürün arayüzünden çıkarılır. İlgili kod eski veri/oturum
  uyumluluğu için çalışır durumda kalabilir; yeni çalıştırma yolu açılmaz.
- Eski Claude/OpenCode sohbetleri çekmecede okunabilir. Bu oturumlara yeni mesaj gönderilmek istendiğinde
  kullanıcıya eski motor bilgisi gösterilir ve işlem DSH'ye yönlendirilir.
- Eski görev kayıtları kuyruğa alınabilir ancak DSH dışı motor anlık görüntüsü açıkça başarısız olur; proot
  süreci otomatik başlatılmaz.
- `agent_run` ve proot tabanlı dış ajan araçları kayıtlı araç listesinden çıkarılır.
- Yeni APK'ya Ubuntu rootfs ve proot native kütüphaneleri paketlenmez; böylece indirme/APK boyutu gereksiz büyümez.
  Eski cihazlardaki mevcut rootfs verileri silinmez, yalnız yeni kurulumlarda bulunmaz.

## Sonuçlar

Tek model servis ekranı, tek yetkilendirme akışı ve Ubuntu indirmeyen sade bir ilk kullanım kalır. Mevcut
sohbet verileri korunur.
