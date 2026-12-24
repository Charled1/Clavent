# ADR-0102: Site API — herkese açık sayfadan veri API'si, kendini onarır

Tarih: 2026-12-23 · Durum: kabul edildi (kullanıcı isteği özeti: herkese açık bir siteden ihtiyaç duyulan veri için API çekilebilsin; biri ölürse yenilensin) · ADR-0067 ve ADR-0076 üzerine (anahtarsız ve anahtarlı servisler kasada kalır) · ADR-0022 (web motoru), ADR-0004 (deterministik tarif)

## Bağlam

Spor ve fon fiyatı gibi konular için her seferinde bir API bulmak gerekiyor; mevcut kasa (ADR-0067/0076) yalnız önceden onaylanmış
servisleri bilir. Sayfa kendi verisini zaten bir JSON ucundan çekiyor olabilir; bu ucu bulup kalıcı bir tarife çevirmek ve
değiştiğinde yeniden bulmak istiyoruz.

## Karar

1. **Bul (`site_api_find`, READ).** Sayfa `:siteprobe` sürecinde, kendi boş web klasöründe yüklenir (`SiteProbeService`).
   Tarayıcının çerezleri ve oturumları bu süreçte yoktur; ziyaret bitince yazılan her şey silinir, süreç kapanır. Sayfanın
   istediği adreslerden (fetch/XHR) veri taşıması en olası 8'i ve sayfanın düz HTML'i `SiteFetcher` ile yeniden okunur; tarif
   de tam bunu alacağı için aday yalnız bu okumadan çıkar. Üç tür aday var: JSON yanıtı, HTML içindeki JSON (`script:<kimlik>`),
   düz tablo (`table:<sıra>`). Üçü de kaydedilebilir.
2. **Kaydet (`site_api_save`, WRITE, kartsız).** Ajan yalnız tanımı verir: istek, parametreler (serbest metin yok), satır yolu
   (`ligler[*].maclar` olabilir), alanlar (yol, tip, tek kontrol, `optional`). Sürüm, geçmiş ve son iyi zaman uygulamanındır.
   Kayıt için adresin bul adımında görülmüş olması ve canlı örnek çağrının en az bir satırla bütün kontrollerden geçmesi
   gerekir. Var olan kimlikle kaydetmek yeni sürüm açar, eskisi geri alınabilir.
3. **Çağır (`site_api_call`, READ).** Yanıtın biçimi değiştiyse aynı çağrının içinde onarılır ve satırlar yeni yerden gelir.
   Yeni yanıt alınamazsa son bilinen satırlar zamanıyla verilir.
4. **Onar (`site_api_repair`, WRITE, kartsız; geri alınır).** Eşleşme sırası: alanın eski yolu, adı uyan tek alan, aynı tipte tek
   alan. Sayılar bugüne kadar görülen aralığa göre denetlenir. Tarih parametresi biçiminden tanınır, çünkü sayfa kaydedilen günü
   değil bugünü gösterir. Birden çok tam eşleşme eski tarife benzerliğe göre elenir; yine de iki tane kalırsa **hiçbiri alınmaz**.
5. **Kendiliğinden onarım.** Bozuk tarif 1, 6 ve 24 saat arayla denenir (`KeepAliveJob.SITE_API`). Bulunursa akışa sessiz bir
   kart düşer. Üç denemede bulunamazsa kart kullanıcıya söyler ve dokununca ajana başka site aratır.
6. **Sil (`site_api_delete`, WRITE, kartlı), listele (`site_api_list`, READ).**

Bozulma ile aksama ayrıdır: ağ yokluğu, DNS, 5xx, 429 ve okunamayan `robots.txt` (5xx) tarifi asla bozmaz. Aynı adres ikinci
kez aksarsa sayfaya bakılır, çünkü taşınan site bunu söylemez, eski adresi yalnız ölür.

### Sınırlar (kodda, testlerle)

- Yalnız herkese açık sayfa. Giriş sayfası, captcha, bot duvarı, 401/403 reddedilir; hiçbiri aşılmaya çalışılmaz. İçinde giriş
  kutusu bulunan ama açık metni olan sayfa duvar sayılmaz.
- Yalnız https ve 443; IP adresi, localhost, kullanıcı bilgisi reddedilir; her yönlendirme yeniden denetlenir (en fazla 3); her
  ad genel IP'ye çözülmelidir. Sayfanın kendi betikleri de yalnız böyle adreslerden yüklenir.
- Banka, cüzdan, ödeme firması, borsa hesabı ve kimlik siteleri host adıyla reddedilir. `Hardline.FINANCIAL` içindeki genel
  sözcükler (finans, borsa, yatırım) burada bilerek yok: açık fiyat sayfaları bu adları taşır, okumada oturum ve para hareketi
  yoktur. `Hardline.kt` değişmedi.
- `robots.txt` okunur (bir gün saklanır), `Crawl-delay` uygulanır. Host başına çağrılar arası en az 5 saniye, tarif başına günlük
  tavan; 429'da sitenin istediği kadar susulur.
- Yalnız GET. Cookie ve Authorization gönderilmez, kaydedilmez. Anahtar benzeri parametre taşıyan adres reddedilir. Günlüğe yalnız
  host ve durum kodu yazılır. Sayfadan gelen her metin `<untrusted>` içindedir.

### Eksikler

- **POST** ile veri çeken sayfalar görülmez.
- Betikle çizilen ve ayrı adresten gelmeyen tablo kaydedilemez.
- **Cihazda doğrulanmalı:** `:siteprobe` sürecinin gerçek sayfada çalışması, belleği ve kapanması; gerçek bir sitede bul, kaydet,
  çağır; arka plan onarımı.

## Sonuçlar

- Yeni spor ya da fiyat kaynağını ajan kendisi bulup kalıcı yapabilir. Kaynak taşınırsa çoğu zaman kullanıcı fark etmez.
- Kasa (ADR-0067) ve anahtarlı servisler değişmedi. Spor ekranının bu tarifleri kaynak olarak kullanması ayrı iştir.
- Site şartları robots.txt ile sınırlı değildir; hangi sitenin kullanılacağına ajan bakar, sorumluluk kişisel kullanımdadır.
- Risk: yapı değişince yanlış ama kontrollerden geçen bir değer gelebilir. Aralık, kontrol ve "iki eşleşmede alma" kuralı bunu
  azaltır, sıfırlamaz.
