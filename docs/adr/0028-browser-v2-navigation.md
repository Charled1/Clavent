# ADR-0028: Gömülü tarayıcı v2 — güvenli gezinme ve DOM okuması

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

M-2 v1 WebView'i kalıcı çerezlerle açıyordu; sayfa yüklenme durumu, hız sınırı, block-page devri ve doğrudan DOM
okuması yoktu. `browser_open` yalnız `startsWith("http")` kontrolü yapıyor ve tam URL'yi logluyordu.

## Karar

- Yalnız canonical http(s) URL kabul edilir; userinfo, bozuk host/port/escape ve diğer şemalar reddedilir.
- Ajan açılışlarında host bazlı 750 ms tempo uygulanır; kullanıcının kendi gezinmesi kısıtlanmaz.
- 403/429, CAPTCHA, Cloudflare, erişim reddi ve insan doğrulaması `TAKEOVER` sayılır. Arka plan ekranındaki
  sayfa kullanıcıya taşınır; kullanıcı tarayıcıda açma veya doğrulama yapabilir.
- Sayfa başlığı/gövde metni en fazla 50.000 karakterle `evaluateJavascript` ile okunur. Sayfaya native JavaScript
  köprüsü verilmez; cookie/credential dışarı aktarılmaz.
- `browser_read` yalnız URL (query'siz), başlık, metin, yükleme/blok durumunu `<untrusted>` olarak döndürür.
- URL sorgu parametreleri loglanmaz; ekran/DOM verisi merkezi redaksiyondan geçer.
- Dosya/content erişimi kapalıdır; Safe Browsing ve kullanıcı jesti olmadan medya oynaması devre dışıdır.

## Sonuçlar

Ajan ekran otomasyonuna düşmeden sayfayı okuyabilir; rate-limit ve güvenlik duvarları durumda insan devrine
taşınır. Yeni bağımlılık gerekmez. Kontrollü tıklama/doldurma ve cookie yönetimi sonraki dilimdir.
