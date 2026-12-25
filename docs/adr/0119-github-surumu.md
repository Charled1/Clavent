# ADR-0119: Sürümleri GitHub derler ve yayınlar

Durum: kabul (kullanıcı 2026-12-25)

## Bağlam
İlk PR birleşti ama telefona gidecek APK çıkmadı: GitHub'daki kontrol `libclavent_forge.so` olmadığı için hep kırmızıydı ve
sürümü yalnız geliştirme bilgisayarı çıkarabiliyordu. Kullanıcı PR'den APK almak istiyor.

## Karar
1. **PR (`ci.yml`)**: bütün testler ve yayınlanacak olanla aynı release derlemesi koşar. İmza geçici bir anahtarladır; PR gerçek
   anahtarı hiç görmez. `main` yalnız yeşil ve güncel PR kabul eder; doğrudan push ve force push kapalıdır, depo sahibi için de.
2. **Yayın (`release.yml`)**: `main`'e giren commit `version.properties` içindeki numarayı artırdıysa imzalı APK, `.sha256` ve
   uygulamadaki notlarla (tr + en) yayın çıkar. Numara aynıysa yayın çıkmaz.
3. **Numara**: düzeltme son haneyi, yeni özellik ortadakini artırır. Notlar aynı PR'dedir (`ReleaseVersionTest`).
4. **versionCode sürüm adından gelir**: 1.2.3 → 1002003. Commit sayısı iki depoda farklıdır ve telefon küçük sayıyı reddeder.
   Bedeli: aynı adla yapılan iki geliştirme derlemesi aynı kodu taşır; onları `versionName` içindeki commit ayırır.
5. **İmza anahtarı** `release` ortamının gizli değerlerindedir; ortamı yalnız `main` açabilir. Kullanılan hazır adımlar commit
   kimliğiyle sabittir. Yayından önce sertifika ve paket adı denetlenir.

6. **Biçim denetimi** (ktlint, detekt) PR'de ayrı bir iş olarak görünür ama birleştirmeyi engellemez: 2026-12-25'te temel listelerde
   olmayan binlerce eski bulgu vardı. Liste yeniden dondurulunca ya da temizlenince zorunlu olur.

## Riskler
GitHub hesabını ele geçiren kişi imzalı sürüm çıkarabilir. Hesapta iki adımlı doğrulama açık olmalıdır.
Anahtarın asıl kopyası bilgisayardadır; GitHub'daki kopya geri okunamaz, yedek sayılmaz.
