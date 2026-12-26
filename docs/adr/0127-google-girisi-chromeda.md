# ADR-0127: Google girişi gerçek Chrome'da

Durum: kabul (kullanıcı 2026-12-26: "Google hesabımı falan girebileyim").

## Sorun
Google, uygulama içine gömülü tarayıcıda girişi bilerek reddeder. Gömülü tarayıcıyı başka bir şeymiş gibi göstermek hem Google'ın
kuralına aykırı hem de hesabı riske atar; yapılmayacak. Başka bir motor (Rust, açık kaynak) da aynı redle karşılaşır.

## Karar
1. Hesap isteyen sayfalar telefondaki **gerçek Chrome'da** açılır: ajan `app_open` (`uri` + `package: com.android.chrome`) ve ekran
   araçlarını kullanır. Girişi kullanıcı kendisi yapar; parola ve kod ajana verilmez.
2. Gömülü tarayıcı bir giriş sayfasına gelince bunu hemen söyler ve sayfayı tek dokunuşla Chrome'da açar.
3. `browser_click` de gönderme, ödeme ve silme düğmelerinden önce sorar; alan doldurma React sayfalarında da çalışır.

## Denenip bırakılan yol
Chrome'un geliştirici kapısı (`chrome_devtools_remote`) Shizuku ile kullanılacaktı. Android 14 emülatöründe SELinux, `shell`
kullanıcısının bu kapıya bağlanmasını reddetti (`avc: denied { connectto } scontext=u:r:shell tcontext=u:r:untrusted_app`); kapı
yalnız `adbd` üzerinden açılıyor. Uygulamanın kendi içinde bir adb istemcisi ve eşleştirme taşıması gerekirdi: yeni bağımlılık ve
geniş bir saldırı yüzeyi. Ekran araçları aynı işi zaten yapıyor.
