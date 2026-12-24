# ADR-0059: targetSdk 28’in korunması ve release imzalama

Tarih: 2026-12-11 · Durum: **kabul edildi** (G2/A5 ADR borcu; ADR-0008’in targetSdk kararını yeniden teyit eder)

## Bağlam
İki uzun süredir kodda yaşayan ama arka planı belgelenmemiş karar:
1. `targetSdk = 28` (compileSdk 36, minSdk 29) — `:app` uyarısı her build’de görünür.
2. Release imzası: repo kökündeki gitignore’lu `keystore.properties` varsa `personalRelease`
   ile imzalanır; yoksa (CI, başka makine) **debug anahtarına düşülür** ve build başarısız olmaz.

## Karar
### targetSdk 28 kalır
- ADR-0008’in gerekçesi sürer: targetSdk ≥ 29, uygulama dizininden program çalıştırmayı
  (W^X / SELinux) engeller; proot altında legacy Claude Code/OpenCode yolları bunu ister.
- ADR-0023 rootfs’i isteğe bağlı Linux eklentisine çevirdi ama legacy motorlar hâlâ
  Ayarlar’da seçilebilir durumda; onlar kaldırılmadan 28’in gerekçesi kalkmaz.
- **Yeniden değerlendirme tetikleyicisi:** (a) legacy motorlar kaldırılırsa veya (b) proot’un
  targetSdk 29+ altında çalışabildiği cihazda ölçülürse targetSdk güncel sürüme çekilir ve
  bu ADR supersede edilir. Ölçüm yapılmadan yükseltme yapılmaz.
- Sonuçları kabul edilir: yeni davranış davetiyeleri (zorunlu edge-to-edge vb.) sürüm
  kontrolüyle yönetilir; uygulama sideload’dur, Play hedefi yoktur.

### Release imzalama
- Kişisel release, yalnızca geliştirici makinesindeki gitignore’lu `keystore.properties`
  (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) ile imzalanır; bu dosya ve
  anahtarlar asla repoya girmez.
- Dosya yokken debug anahtarına düşülmesi **bilinçli** bir geliştirme kolaylığıdır
  (CI ve yeni makineler release APK üretebilsin); dağıtım amaçlı release’ler bu düşüşle
  **yayınlanamaz** — yayın öncesi kişisel keystore’un tanımlı olduğu doğrulanır.
- CI release imzalamaz; yalnız debug + forgeSpike doğrular.

## Kabul ölçütü
- `:app:assembleRelease` her iki durumda da (keystore’lu/keysuz) APK üretir.
- Bu ADR’nin varlığı `BuildGateTest` ile kilitlidir (targetSdk 28 + keystore kararı metinde).

## Reddedilen
- **targetSdk’yı şimdi yükseltmek:** proot’lu yollar ölçülmeden kırılır; ADR-0023 sonrası
  varsayılan yol DSH olsa da legacy yollar hâlâ ürünün parçası.
- **İmzasız/keysuz release’i yasaklamak:** CI ve yeni makine kurulumunu kırar; kişisel
  anahtarı repoya istemek kural 6’ya aykırıdır.
