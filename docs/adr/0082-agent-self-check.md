# ADR-0082: Ajan "bitti" demeden önce kendi sonucunu kontrol eder

Durum: Kabul (2026-12-20). Harness geliştirme planının 4. maddesi. ADR-0040 (sonuç doğrulama), ADR-0050 (araç meta verisi)
ve ADR-0081 (görev listesi) üzerine kurulur; `PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez.

## Bağlam
Telefon araçları her sonucun son satırında değişikliğin geri okunup okunmadığını zaten söylüyordu
(`effect: CHANGED, verification: UNVERIFIED`). Bu kanıt yalnız kullanıcıya gösterilen kartta kullanılıyordu:
- Motor kanıta bakmıyordu. Doğrulanmamış bir işlemden sonra ajan "Wi-Fi açık" deyip görevi kapatabiliyordu (gerçek motorda
  yeniden üretildi).
- Ajan sonucu sonradan kontrol etse bile kart "Sonuç doğrulanamadı" diyor, zamanlanmış görev başarısız sayılıyordu.
- Ajan bir liste maddesini hiç iş yapmadan tamamlandı diye işaretleyebiliyordu.

## Karar
- **Kanıt oturum kaydından okunur** (`self-check.js`). Ek durum tutulmaz, ikinci bir model hakemlik yapmaz, ajanın düz yazısı
  yorumlanmaz.
- **Şüpheli işlem:** sonucu `UNKNOWN`, doğrulanmamış veya çelişkili olan ya da cevabı hiç gelmeyen (kesinti, zaman aşımı, kopan
  bağlantı) yazma işlemi. Onu yalnız *sonradan* yapılan, o işlemi görebilen başarılı bir okuma kapatır. İşlemi tekrarlamak kanıt
  değildir; iki kez olmuş olabilir.
- **Hangi okuma:** eşleme tek yerde, Kotlin `ReadBack` içindedir; araç listesinin `_meta.checks` alanıyla motora gider.
- **`task_done` kapısı:** şüpheli işlem varken reddedilir ve neyle kontrol edileceğini söyler. Hiç başarılı olmamış bir işlem bir
  kez sorulur; işi başka yol yapmış olabilir. Doğrulanamayan şey `unconfirmed` alanına kullanıcının diliyle yazılır.
- **`task_done` çağrılmadan biten tur:** şüpheli işlem başına bir kez kontrole geri gönderilir (`android-self-check`). Ajan
  kullanıcıya soru sorduysa veya görevi bıraktıysa gönderilmez. Başarısız işlemin üstüne düz "bitti" demek de bir kez sorulur
  (ADR-0084).
- **Liste:** son listeden beri hiçbir çağrı başarılı olmadan tamamlanan madde aynı adımda sorulur; engellenmez.
- **Kullanıcıya:** kapanışın son satırı `self-check: confirmed` veya `self-check: unconfirmed: …` olur. Uygulama bunu yalnız
  `task_done` sonucunda okur. Kart "sonuç kontrol edildi" der veya ajanın neyi doğrulayamadığını kendi cümlesiyle gösterir.

## Sonuçlar
+ Kendi sonucunu kontrol eden zamanlanmış görev artık başarılı sayılır.
+ Şüphe yoksa ek model çağrısı yoktur. Olağan ekran işlerinde ajan zaten ekranı yeniden okuduğu için kural tetiklenmez.
− Şüpheli işlemle biten tur en az bir okuma ve bir kapanış adımı uzar.
− Okumanın doğru hedefe bakıp bakmadığını ve cevaptaki bilgilerin doğruluğunu motor denetlemez; kararı ajan verir.
− Cevabını soruyla bitiren ajan kontrole gönderilmez; bu durumda kart yine "Sonuç doğrulanamadı" der.
− Alt ajanlarda yalnız `task_done` kapısı geçerlidir.

## Cihazda doğrulama
1. Bir uygulamada kayıtlı şifreyi doldurmasını iste (şifre alanı geri okunmaz, sonuç `UNVERIFIED` döner). Ajan ekranı yeniden
   okumadan "bitti" dememeli.
2. Çok adımlı bir görev ver. Bitiş satırı "sonuç kontrol edildi" demeli veya neyin doğrulanamadığını yazmalı.
