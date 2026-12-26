# ADR-0077: GitHub Releases üzerinden uygulama içi güncelleme denetimi

Tarih: 2026-12-16 · Durum: kabul

> Değişiklik (2026-12-24, kullanıcı): kanal açıldı, `REPO = "Charled1/Clavent"`. Sürüm adı `version.properties` dosyasındadır; her sürüm
> numarayı artırır ve notlarını iki dilde yazar (`ReleaseVersionTest`). Geçmişsiz açık kopyada commit sayısı aynı dosyadaki `code` olur.

## Bağlam

Uygulama yandan yükleniyor (sideload); şu an güncellemeler `scripts/user-test-build.ps1` ile USB üzerinden
gidiyor. GitHub deposu henüz herkese açık değil. Ayarlar → Hakkında ekranında (Stitch 31) güncelleme denetimi
satırı bilerek çizilmiyor: arkasında kanal yok.

İstenen akış: Hakkında → "Güncellemeleri denetle" → GitHub Releases'ta daha yeni imzalı bir APK varsa indir →
yerelde doğrula → sistem kurulum ekranını aç. Arka-plan yoklaması bu ADR'nin kapsamında değildir; denetim
yalnız kullanıcının dokunmasıyla olur.

## Karar

### 1. Kaynak: tek sabit, boşsa kanal kapalı

- Kaynak tek sabittir: `UpdateChannel.REPO` (`<owner>/<repo>`). Varsayılan **boş**tur; boşken satır
  "Güncelleme kanalı henüz açık değil" gösterir ve **hiçbir ağ çağrısı yapılmaz**.
- Doluysa uç: `https://api.github.com/repos/<owner>/<repo>/releases/latest`. Kimlik doğrulama yoktur;
  bu yüzden depo herkese açık olmadan sabit doldurulamaz. İstek `Accept: application/vnd.github+json` ve
  açıklayıcı bir `User-Agent` gönderir.
- Yeni bağımlılık yok: HTTP için uygulamada zaten kullanılan `HttpURLConnection` deseni
  (`futures/Http.kt`, `voice/PiperModel.kt`), JSON için mevcut `kotlinx.serialization`,
  doğrulama için `java.security.MessageDigest` ve `PackageManager` API'leri kullanılır.

### 2. Release sözleşmesi

- Asset'ler: imzalı `.apk` ve onun `.apk.sha256` dosyası. İkinci dosyanın biçimi
  `scripts/user-test-build.ps1`'in `dist/` altına yazdığı biçimdir: `<64 hex>␣␣<dosya adı>` (satır sonu
  olabilir). Dosya adı alanı APK adıyla eşleşmeli; eşleşmezse dosya bozuk sayılır.
- `tag_name` (örn. `v1.2.0`) ve `body` (sürüm notları) ekranda gösterilir. Etiket karşılaştırması yalnız
  sunum katmanıdır ("bu sürüm zaten kurulu mu?"); asıl sürüm kararı indirilen APK'nın `versionCode`'undan
  verilir (§3.1).
- APK asset'i yoksa ya da `.sha256` arkadaşı yoksa güncelleme **teklif edilmez**; sessizce eski/USB yolu kalır.

### 3. Doğrulama: dördü de geçmeden kurulum ekranı açılmaz

İndirilen dosya `cache/update/` altına, boyut sınırıyla (512 MiB; asset boyutu da akış sırasında da aşılırsa
red) indirilir. Kurulumdan önce hepsi geçmelidir; biri kalırsa dosya **silinir**, kullanıcıya anlaşılır bir
neden gösterilir ve hiçbir şey kurulmaz:

1. İndirilen APK'nın `versionCode`'u (`PackageManager.getPackageArchiveInfo`), kurulu sürümünkinden
   **büyük** olmalı (eşit/eski → "daha yeni değil" reddi).
2. İndirilen APK'nın paket adı bizimkiyle **birebir eşit** olmalı.
3. Dosyanın SHA-256'sı, `.apk.sha256` assetindeki değerle eşit olmalı.
4. APK'nın imza sertifikasının SHA-256'sı, **kurulu uygulamanın** imza sertifikasının SHA-256'sına eşit
   olmalı. Karşılaştırma çalışma anında yapılır; parmak izi koda gömülmez (imza anahtarı değişirse eski
   kurulum kendini güncelleyemez — bu bilinçli davranıştır, anahtar dönüşü manuel/USB yoluyladır).

Bu dört denetim, bozuk/yanıltıcı bir release'i zararsız kılar: TLS bile kırılsa
imza denetimi (4) sahte APK'yı durdurur; SHA-256 (3) indirme bozulmasını yakalar.

### 4. Kurulum adımı PolicyEngine'den geçer; ajan kuramaz

- Kurulum, `PhoneTool` arayüzünü uygulayan **yalnız-Hakkında-ekranına-özgü** bir araçla tanımlanır
  (`app_update_install`, risk `WRITE`) ve `PolicyEngine.check` üzerinden geçer. Araç MCP kayıt listesine
  **eklenmez**: ne gömülü DSH ne de başka motor bu aracı çağırabilir. Ajanın yapabildiği en fazla,
  ileride ayrı bir işle, "güncelleme var"ı kullanıcıya söylemektir; kurulum onun için de imkânsızdır.
- Onay, `TaskCalls.UserOnly` işaretiyle zorlanır: tam onay modu, sessiz saat ve kapsamlı izinler bu kartı
  atlayamaz. Kullanıcı hem Hakkında'daki dokunmayı yapar hem onay kartını cevaplar. Hiçbir yol otomatik değildir.
- Hardline gevşemez: bu akış shell komutu çalıştırmaz, kendi paketini hedefleyen bir `pm install` kullanmaz;
  sistem kurulum ekranı tek yetkili kurulum yoludur. `Hardline.kt`'ye bu iş için dokunulmaz.

### 5. REQUEST_INSTALL_PACKAGES

- Manifest'e `android.permission.REQUEST_INSTALL_PACKAGES` eklenir. Gerekçesi tek: doğrulanmış APK için
  sistem kurulum ekranını (`ACTION_VIEW`, `application/vnd.android.package-archive`, FileProvider URI'si)
  açabilmek. İzin yoksa kurulum ekranı açılmaz; kullanıcıya açıklama gösterilir ve
  `ACTION_MANAGE_UNKNOWN_APP_SOURCES` sayfası açılır.
- FileProvider mevcut yapıdır (`${applicationId}.files`, `exported=false`); yalnız `cache/update/`
  yolu eklenir. Dosya URI'si kurulum ekranına geçici okuma izniyle verilir.

### 6. versionCode her sürümde artmalı: git commit sayısı

> ADR-0119 (2026-12-25) bu bölümün yerini aldı: sayı artık sürüm adından gelir.

- Eski sabit `versionCode = 8` kaldırıldı. Artık `versionCode`, `git rev-list --count HEAD` değeridir;
  `master` geçmişi büyüdükçe kendiliğinden ve monoton artar. Alan derinliği tam olmayan (shallow) bir
  checkout farklı (küçük) bir sayı üretir; release build'leri tam geçmişli checkout'tan yapılmalıdır.
- Build kontrolü: `verifyVersionCode` görevi, sayının eski sabiti (8) aşmadığını varsayarsa build'i kırar —
  8 ile kurulu sürümlerin güncelleme alabilmesi için yeni kod her durumda 8'den büyük olmalıdır.
- `versionName` etiketi (`1.1.0-<kısa hash>`) sunum içindir; güncelleme kararı ondan verilmez (§2, §3.1).

### 7. Paket adı değişimi (dev.clavent, 2.0) güncelleme değildir

`dev.claudephone` → `dev.clavent` geçişi farklı bir `applicationId` demektir: Android için farklı
uygulama, ortak güncelleme yolu yoktur. Bu geçiş yedek-geri yükle göçüdür (B2 işi). Güncelleyici bunu
yapısal olarak engeller: §3.2 paket eşitliği şartı, yeni paketin APK'sını eski kurulumda reddeder (ve tersi).
Denetleyici, paket kimliği değişiminden **sonraki** sürümlerde, yeni kimlik altında çalışmaya başlar.

### 8. Obtainium uyumluluğu

Obtainium, GitHub Releases'taki APK asset'ini okuyabilir; uyumluluk için gereken tek şey olağan
release + APK asset'idir. `.apk.sha256` arkadaşı Obtainium tarafından yok sayılır, uygulama-içi
denetleyici için şarttır. İleride IzzyOnDroid (F-Droid ana deposu ML Kit yüzünden uygun değil) yolu
ayrı bir iştir; bu ADR yalnızca GitHub kanalını tanımlar.

## Tehdit modeli eklemeleri

| Tehdit | Örnek | Savunma |
|---|---|---|
| Sahte/bozuk release APK'sı | Ele geçirilmiş release, yanlış asset yüklemesi | §3'ün dördü birden; imza sertifikası eşitliği (4) kurulu uygulamaya karşı çalışma anında |
| Ağda araya girme (TLS kırılırsa) | Sahte GitHub yanıtı | İmza (4) + SHA-256 (3); bozuk JSON sessizce "teklif yok"a düşer, kurulum açılmaz |
| Ajanın sessizce kendini güncellemesi | Model, güncelleme aracını çağırıp onay kartını atlar | Araç MCP listesinde yok; onay `UserOnly` — tam onay/sessiz saat bile atlayamaz (§4) |
| Yanlış pakete güncelleme | Yeni kimlikli APK'nın eski kuruluma sunulması | Paket adı eşitliği (§3.2) |
| İndirilmiş dosyanın cache'te kalması | Reddedilen APK'nın sonra kullanılması | Her redde dosya silinir; yalnız `cache/update/` FileProvider ile paylaşılır |

## Sonuçlar

- Artı: Depo herkese açılınca tek sabit doldurulur; o güne dek sıfır ağ trafiği, sıfır yeni bağımlılık.
  Doğrulama yeni kod yolu gerektirmez sistem kurulum ekranı Android'in kendi imza denetiminden de geçer.
- Eksi: İmza anahtarı değişirse uygulama-içi güncelleme kendiliğinden çalışmaz; USB yolu gerekir
  (anahtar yedeği OneDrive'da tutulan mevcut süreç bu riski azaltır).
- Risk: GitHub API hız sınırı (kimliksiz saatte 60 istek) yalnız manuel denetimle sorun değildir; arka-plan
  yoklaması eklenirse ADR revizyonu ve hız-sınır disiplini gerekir. (Eklendi: ADR-0126.)
