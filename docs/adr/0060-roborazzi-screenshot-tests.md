# ADR-0060: Roborazzi ile Compose screenshot testleri

Tarih: 2026-12-11 — Durum: **kabul edildi** (G2/A3; kullanıcı onayı 2026-12-11)

## Bağlam
G2/A3 screenshot test altyapısı istiyor. Mevcut yığın: birim testleri JUnit4 (Robolectric yok),
instrumented testler androidx.test. Compose ekranlarında görsel gerilemeler (tema, boşluk, durum
görünümleri) mevcut testlerle yakalanmıyor; cihazsız ve CI'da koşan görsel kilit gerekiyor.

## Karar
- **Roborazzi** (`io.github.takahirom.roborazzi`, sürüm katalogda pinli): JVM üzerinde Robolectric
  ile Compose screenshot üretir; baseline PNG'ler repoda tutulur, karşılaştırma CI'da koşar.
- **Robolectric** yalnızca screenshot testleri için `testImplementation` olarak eklenir; üretim
  bağımlılıklarına girmez. `@GraphicsMode(NATIVE)` zorunludur.
- İlk kapsam dar tutulur: tema bileşenleri ve durum görünümleri (StateDot, CpButton varyantları).
  Ekran bütünü screenshot'ları sonraya bırakılır; her yeni screenshot, bileşenin yanında
  gerekçesiyle eklenir.
- Baseline üretme: `./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true`
  (build, bu property'yi test sistem property'sine çevirir). Kayıt dışı koşuda fark = test failure.
- PNG'ler `app/src/test/screenshot/` altında tutulur; görsel diff'ler inceleme sırasında görüntüyle
  değerlendirilir.

## Sonuçlar
+ Cihazsız, deterministik görsel gerileme kilidi; CI `test` adımı screenshot'ları da kapsar.
+ Yeni test bağımlılıkları yalnızca test kapsamındadır; APK boyutu ve runtime etkilenmez.
− İlk kayıtta platform font/render farkları görülebilir; kayıt makinesi (JDK 21) referans ortamdır.
  Farklı makinede baseline yenilenmesi gerekebilir — bu, beklenen bakım maliyetidir.
− Yeniden değerlendirme tetikleyicisi: Roborazzi bakımsız kalırsa veya Robolectric render'ı
  cihazdan belirgin saparsa Paparazzi'ye geçilir ve bu ADR supersede edilir.
