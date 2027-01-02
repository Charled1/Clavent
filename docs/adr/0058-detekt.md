# ADR-0058: detekt statik analizi (baseline ile)

Tarih: 2026-12-10 · Durum: **kabul edildi** (G2/A2 dilimi; orion-v2-rota-haritasi A2)

## Bağlam
ktlint yalnız biçim denetler. Kod tabanında biçim dışında yakalanabilecek sorunlar
(kullanılmayan değişkenler, sihirli sayılar, boş bloklar, uzun fonksiyonlar…) için ikinci
bir kapıya ihtiyaç var. ktlint’in baseline’ı (ayrı commit) kapıyı yeşile çevirdi; detekt’te
aynı yol izlenerek kapı baştan yeşil başlıyor. AGP 8.12 + Kotlin 2.2 üzerinde detekt
1.23.8’in çalıştığı bu dilimde doğrulandı.

## Karar
- **detekt 1.23.8** (`io.gitlab.arturbosch.detekt`, sürüm kataloğunda) `:app`’e uygulanır.
- **Varsayılan kural kümesi** kullanılır (`buildUponDefaultConfig`); özel yapılandırma
  dosyası yok, kurallar ihtiyaç çıktıkça buradan gevşetilir/sıkılaştırılır.
- **Baseline** (`app/config/detekt/baseline.xml`, `./gradlew :app:detektBaseline` ile
  üretildi): mevcut bulgular donar; **yeni bulgu CI’da detekt’i düşürür**. Baseline’ı
  küçültme yolu, dokunulan dosyadaki bulguları düzeltip baseline’ı yeniden üretmektir.
- **CI**: Lint adımının yanına `./gradlew :app:detekt` adımı eklenir.
- Tip çözümlemeli (type-resolution) varyant görevleri kullanılmaz; toplu `detekt` görevi
  yeterlidir (deneysel görevler sürüm yükseltmede ayrıca değerlendirilir).

## Kabul ölçütü
- `:app:detekt` yeşil; baseline varken rapor sayısı sıfır.
- Negatif kontrol: geçici ihlal dosyası (TODO yorumu + kullanılmayan değer) `detekt`’i
  3 ağırlıklı bulguyla düşürdü; dosya kaldırılınca yeşil.
- Kurulum testi (`BuildGateTest`): plugin, baseline yapılandırması/dosyası, bu ADR ve CI
  adımı birlikte kilitli.

## Bilinen artık riskler
- Baseline yaklaşık 1 MB ve mevcut bulguları gizler; bulguların tek tek kapanması süreç
  işidir, bu ADR onları kabul etmez — yalnız kapıyı bugün yeşil, yarın hassas yapar.
- detekt 1.x hattında; 2.0’a geçiş ayrıca değerlendirilir (Kotlin sürüm uyumu izlenir).
- Toplu `detekt` görevi tip çözümlemesizdir; bazı kural aileleri (örn. tür bilgisi
  isteyenler) bu modda çalışmaz.

## Reddedilen
- **Tüm bulguları şimdi düzeltmek:** binlerce bulguluk dev diff; her dosyaya dokunup
  davranışı korkutan bir toplu değişim olurdu. Baseline + dokundukça düzeltme aynı
  korumayı küçük adımlarla verir.
- **detekt 2.0 alpha:** kararsız sürüm üretim kapısına konmaz.

## Sonuç
Yeni bağımlılık = bu ADR (kural 7): `io.gitlab.arturbosch.detekt:detekt-gradle-plugin`
1.23.8, yalnız build-time.

## Ek (2026-12-12): Composable adlandırması
`app/config/detekt/detekt.yml` varsayılan kurallara tek sapma ekler: `FunctionNaming`, `@Composable`
işlevleri atlar (Compose kuralı gereği PascalCase). Bu kuraldan doğan ~450 baseline girdisi silindi;
diğer tüm kurallar ve baseline akışı aynen geçerlidir.

## Ek (2026-12-25, 1.8): tek kural dosyası, sıfır biçim istisnası
- Bütün modüller tek dosyayı kullanır: `config/detekt.yml`; kök `build.gradle.kts` onu her modüle bağlar.
- ktlint'in temel listeleri silindi, kod baştan sona biçimlendirildi. Satır sınırı 200'dür; üretilmiş `uniffi` dosyaları dışarıda kalır.
- Kapatılan kurallar kusur değil üslup sayanlardır: sihirli sayı, satır uzunluğu, yıldızlı import, dönüş ve fırlatma sayısı, işlev sayısı,
  döngüdeki atlama sayısı, dosya adı. `@Composable` işlevler uzunluk, karmaşıklık ve parametre sayısı kurallarının dışındadır.
- Donmuş bulgu yaklaşık 8.000'den 623'e indi. Yeni bulgu yine denetimi düşürür.
- `style` artık birleştirme için zorunlu olan `build` işinin parçasıdır.

## Ek (2027-01-02): liste bir kez büyüdü
`main` bir süre `style` denetimi kırmızıyken birleşmişti. Kod yeniden biçimlendirildi (davranış değişmedi), 126 bulgunun 54'ü kodda düzeltildi,
kalan 72'si proje sahibinin onayıyla bir kez listeye girdi; karşılığını yitirmiş 36 satır listeden düştü (612 → 648). Yeni bulgu yine denetimi düşürür.
