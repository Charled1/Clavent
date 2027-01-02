# Tek motor · doğrulama notu

Sohbet ve otomasyon aynı Blood çekirdeğine gider. Eski hizmet, Android servis arayüzü ve Node paketleme yolu kaldırıldı. Dsh adını taşıyan bazı Kotlin tipleri, kayıt anahtarları ve sohbet test verileri uyumluluk içindir. Sürüm notu betiği bilgisayarda Node kullanır.

## Tekrarlanabilir kontroller

Linux üzerinde JDK 21 ve Clang ile depo kökünden çalıştır.

```sh
bash native/beyin/build.sh host
./gradlew -PrequireBrain=true :brain:testDebugUnitTest :engine:testDebugUnitTest :app:testDebugUnitTest
```

CI ve deneme dalının test adımı yerel kitaplığı derler. Zorunlu modda kitaplık yüklenemezse dört çekirdek test sınıfı başarısız olur. Sahte model, araç tekrarlarını ve yardımcıların durdurulmasını sınar.

Yerel Windows denemesinde 119 Blood testi ve 25 protokol kontrolü geçti. Seçilen Gradle testlerinde 901 başarı ve 6 atlama vardı. Dördü sembolik bağlantı, ikisi yerel terminal gerektiriyor. Dört çekirdek sınıfının 24 testi atlanmadan geçti. Bu sonuç bütün uygulama testlerini veya yeni APK’nın telefonda çalışmasını kapsamaz.

Cihaz denemeleri [DENEME.md](DENEME.md) içinde. Yayın ve birleştirme ayrı işlerdir.

**Kurallar:** 2.0 çalışması `main` içindedir ve küçük PR'larla üstüne sürer. Yeşil adımları ajan birleştirebilir. Sürüm numarası bütün adımlar bitmeden artmaz: `main`'de artınca paket kendiliğinden yayımlanır. Bitince `.apk` ve `.exe` aynı sürümde çıkar (proje sahibi, 2 Ocak 2027). `Charled1/marrow` deposuna yazma. Depo herkese açıktır; kişi adı, e-posta, cihaz adresi ve klasör adı koyma. Gerçek parayla işlem, gerçek paylaşım ve gerçek PR denemesi yok. Durdur, onay soruları ve Vadeli'nin zarar sınırı kalır. Bugünkü özelliklerden hiçbiri düşmez. Yeni kütüphane eklemeden önce proje sahibine sor. Depoya anahtar ya da kişisel veri koyma.

`derle` ve `ekran` dalları yalnız eski özel depoda koşar: deneme imzası oradadır. `derle` dalına gönderilen kod derlenir ve denenir; aynı anda tek kişi göndersin, yenisi eskisini iptal eder.

## Nerede kaldık (2 Ocak 2027)

PC sürümü `pc/` altında ve tamamen Blood ile yazılıyor; telefonla birlikte yayımlanacak. Sıra ve geçme ölçütleri [PLAN-PC.md](PLAN-PC.md) içinde.

- Adım 15 (telefonu bağla) yazıldı.
- Adım 21 sürüyor: eksik FFmpeg (ADR-0151) ve sohbette izin kartı ile geri sayımsız onay (ADR-0152) ve ajanın kendi kartı, telefonda ve PC'de (ADR-0153), sohbette eski → yeni ayar kartı (ADR-0154), anahtarı sohbette isteyen kasa kartı (ADR-0155). Sırada öteki bölümler.
- Adım 16 yazıldı (ADR-0150); simge, bildirim, gerçek uyku ve 8 saat açık kalma son denemede bakılacak.
- Adım 22 Sol'ün ajan mantığı incelemesinden geldi. Adım 17 (kurulum dosyası) en son.
