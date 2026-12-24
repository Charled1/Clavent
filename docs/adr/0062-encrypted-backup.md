# ADR-0062: Şifreli yedek ve geri yükleme

Tarih: 2026-12-12 — Durum: **kabul** (P0-03 işi; kapsam ve politika bu ADR'de sabitlenir)

## Bağlam
Kullanıcıya açık yedek/geri yükleme yok; veri kaybı riski en yüksek P0 (01-p0-is-listesi P0-03).
Veri dağınık: Room `budget.db` (data), `health.db` (health), `memory.db` (memory) ve SQLite
`futures.db` (futures), `SharedPreferences` dosyaları (`settings`, `health`, `futures`, `chat`, …)
ve `filesDir` altında çalışma alanı (`home/`), dsh sohbet günlüğü (`dsh-log/`), projeler
(`projects.json`) ve kurulu beceriler (`dsh-home/skills`, `dsh-home/skills-disabled`).
Sırlar ayrı durur: `SecretStore` (`secrets` prefs'i; API anahtarları, Binance anahtarları, cihaz
PIN'i, uygulama parolaları, MCP tokenları) Android Keystore anahtarıyla şifrelidir ve anahtarın
kendisi cihazdan çıkmaz (ADR-0024, ADR-0042). Sağlık değerleri de alan düzeyinde Keystore
anahtarıyla şifrelidir (`health.db` içindeki payload; ADR-0045).

## Karar
1. **Kapsam (dahil).**
   - **Veritabanları:** `budget.db`, `health.db`, `memory.db`, `futures.db`. Kopya, ham dosya
     kopyası değildir: her DB için `VACUUM INTO` ile tutarlı, bağımsız bir kopya üretilir
     (WAL yan dosyaları kopyalanmaz; yarım yazılmış transaction kopyaya girmez). `VACUUM INTO`
     başarısız olursa `PRAGMA wal_checkpoint(TRUNCATE)` + ana dosya kopyası yedeği kullanılır.
   - **Tercihler:** `shared_prefs/*.xml` dosyaları; **`secrets.xml` kesinlikle hariç.** Buna ek
     olarak anahtar adı sır desenine uyan girdiler (segmentlere ayrıldığında `key`, `secret`,
     `token`, `password`, `passwd`, `pin`, `credential` vb. içerenler) XML'den çıkarılır.
   - **Seçili dosyalar:** `files/home`, `files/dsh-log`, `files/projects.json`,
     `files/dsh-home/skills`, `files/dsh-home/skills-disabled`. Sembolik bağlar izlenmez,
     arşive girmez.
2. **Kapsam (hariç, istisnasız).** API anahtarları, tokenlar, parolalar, cihaz PIN'i, uygulama
   parolaları, Binance anahtar/secret çifti, MCP anahtarları, `SecretStore` değerlerinin tamamı
   ve **Keystore anahtar malzemesi** (cihazdan çıkamaz) asla dışa aktarılmaz; "sırları dahil et"
   seçeneği yoktur. Geri yükleme sonrası kullanıcı anahtarlarını yeniden girer. Sağlık
   payload'ları cihaz anahtarına bağlı olduğundan yeni cihazda okunamaz (satır atlanır);
   aynı cihazda geri yüklemede anahtar durduğu için okunur kalır.
3. **Arşiv biçimi.** Önce bir zip üretilir: `manifest.json` + `databases/<ad>.db` +
   `shared_prefs/<ad>.xml` + `files/<filesDir'a göreli yol>`. Manifest şunları taşır: biçim
   sürümü, uygulama sürümü, üretilme zamanı, her veritabanının adı ve **şema sürümü**
   (kopyanın SQLite `user_version` değerinden okunur), tercih listesi ve dosya listesi
   (adı + boyutu). Zip'in tamamı şifrelenir; dışa çıkan tek dosya şifreli kaptır.
4. **Şifreleme.** AES-256-GCM (128 bit etiket) + PBKDF2WithHmacSHA256 ile anahtar türetme:
   üretimde en az 600.000 tur (taban 210.000), her yedekte rastgele 16 bayt tuz ve 12 bayt IV.
   Kap biçimi: sihirli üstbilgi + tur sayısı + tuz + IV + şifreli zip. Açmada tur sayısı üst
   sınırla doğrulanır (el yapımı kaptan DoS yapılamaz). **Etiket doğrulanmadan hiçbir şey
   yazılmaz:** yanlış parola veya kurcalanmış arşiv, etiket denetiminde patlar; düz metin
   yalnız uygulama özelinde geçici dizine çıkar, hedef dosyalara hiç dokunulmaz.
5. **Parola politikası.** En az 8 karakter; olduğu gibi (kırpılmaz), yedek alırken tekrarı istenir
   ve eşleşmesi denetlenir. Parola saklanmaz, loglanmaz, geri getirilemez; unutulursa yedek
   açılamaz (uygulama parolayı kurtarma yolu sunmaz).
6. **Geri yükleme akışı.** (a) Parolayla aç ve etiketi doğrula. (b) Manifesti oku; biçim sürümü,
   veritabanı adları (bilinen liste dışı red), ayar/dosya kökleri (bilinen kökler dışı red) ve
   şema sürümlerini doğrula: **kaptaki şema, kurulu APK'nın şemasından yeni ise geri yükleme
   reddedilir**; eskiyse izin verilir ve Room migration'ları bir sonraki açılışta çalışır.
   (c) Zip'i geçici dizine çıkar; her girdi adı kaçış denetiminden geçer (`..`, mutlak yol,
   ters eğik çizgi, kök dışı hedef reddedilir) ve zip girdiler kümesi manifestteki listeyle
   birebir aynı olmalıdır. (d) Atomik değişim: hedef dosyalar önce yana alınır, yenileri
   taşınır; veritabanlarının `-wal`/`-shm`/`-journal` yan dosyaları da temizlenir (eski WAL
   yeni DB'ye uygulanamaz). Ortada hata olursa yanına alınanlar geri konur. (e) Tercih
   dosyalarına yazarken sır filtresi bir kez daha uygulanır (savunma derinliği).
   (f) **Uygulama yeniden başlatılır:** açık Room bağlantıları eski dosyayı, bellek içi
   `SharedPreferences` eski durumu tutar; değişim dosyaya yapıldıktan sonra süreç bilinçli
   olarak kapatılıp yeniden açılır. Yeniden başlatma olmadan "geri yüklendi" denmez.
7. **Erişim.** Yalnız SAF (`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`) kullanılır;
   yeni izin istenmez, depolama izni gerekmez. UI: Ayarlar > Backup sayfası (Yedek al / Geri
   yükle, parola diyalogları, manifest önizlemesi ve üzerine-yazma onayı).

## Sonuçlar
- Artı: yeni bağımlılık yok (yalnız `javax.crypto` ve `java.util.zip`); sırlar tasarım gereği
  arşivde yok; yanlış parola/kurcalama hedefe yazmadan reddedilir; eski şema Room
  migration'larıyla ileriye taşınır.
- Eksi: parolanın unutulması yedeği erişilmez kılar (kabul edilmiş risk, metni kullanıcıya
  söylenir). Sağlık payload'ları yeni cihazda okunamaz (anahtar cihazda kalır). Aynı anda değişen
  dosyalar için değişim, dosya bazında atomiktir; süreçler arası tam atomiklik yoktur, o yüzden
  adımlar (d)+(f) birlikte uygulanır.
- Testler: round-trip (DB + prefs + dosya → yedek → geri yükle → aynı veri), yanlış parola,
  etiket bozulması (hiçbir şey yazılmaz), sırların arşivde olmadığı, daha yeni şemanın reddi,
  zip yol kaçışının reddi, yarım değişimde geri dönüş.

## Alternatifler
- **Şifresiz zip + ayrıca şifreleme:** sızıntı riski; reddedildi.
- **Sırları da parola şifresiyle dahil etme:** "sırlar dahil" düğmesi güvenilirlik vaadini
  bozar; sırlar geri yüklemede zaten yeniden girilir. Reddedildi.
- **Ham DB dosyası + WAL kopyası:** tutarsız kopya riski; `VACUUM INTO` tercih edildi.
