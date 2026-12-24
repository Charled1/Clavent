# ADR-0056: Rust medya demirhanesi (spike)

Tarih: 2026-12-09 · Durum: **kabul edildi** (2026-12-11) - ölçüm kapısı geçti (cihaz: 512px resize 8-11 ms, P1-P5 araçları cihazda doğrulandı); üretimde UniFFI + JNA ile bağlanır. Ek bağımlılık kapsamı: ADR-0060 test bağımlılıkları ayrıca orada.
Plan: `reports/2026-12-08-orion-medya-office-rust-plani.md` (docs dalı).

## Bağlam
ADR-0007, Rust'ı yalnız ölçülmüş darboğaz (görüntü işleme / set-of-marks / ekran diff / vektör arama) veya proot mini uygulaması için, ayrı ADR ve önce/sonra ölçümü şartıyla kabul eder.
ADR-0016/0032 emsalleri: native iş gerekince önce dar bir dilim (spike) ölçülmüş, sonra kalıcı karar verilmiştir
(wake word modeli, TTS AAR'ı). Medya/office üretimi (görsel dönüştürme, belge üretimi, video montajı) bu kapıdan geçecek ilk iş kalemidir.

## Karar (spike kapsamı)
- `native/forge/` altında tek Rust crate'i: saf görsel işlemleri (`image` crate'i, PNG/JPEG) + el yazısı minimal JNI
  (`dev.claudephone.media.ForgeBridge`: ping, boyut, max-boyuta küçült).
- Spike hiçbir mevcut araca bağlanmaz; `ForgeBridge` yalnız spike dalında durur. Kabul görmezse dal silinir, uygulama kodu değişmez.
- Derlenmiş `.so` repo'ya girmez (`.gitignore` zaten `jniLibs/**/*.so` yok sayıyor); boyut, yerelde derlenerek ölçülür.
- Bağlanma biçimi üretimde ayrıca seçilir: spike el JNI'sidir; UniFFI ancak ölçüm sonrası P1'de değerlendirilir.

## Ölçüm kapısı (P0 kabul kriterleri)
1. Host: `cargo test` yeşil (çekirdek mantık: boyut hesaplama, küçültme, hata yolları). ✔ 2026-12-09: 7/7 test geçti.
2. Android: `aarch64-linux-android` hedefiyle `.so` derlenir; dosya boyutu kaydedilir. ✔ 2026-12-09: `liborion_forge.so` = **800.776 bayt** (strip+LTO+opt s); üç JNI export'u `llvm-nm -D` ile doğrulandı.
3. Kotlin: `ForgeBridge` + birim testi derlenir ve geçer. ✔ 2026-12-09: `:app:testDebugUnitTest --tests ForgeBridgeTest` BUILD SUCCESSFUL.
4. Cihaz: `.so` APK'ya girer, `ForgeBridge.ping()` ve örnek bir resize cihazda çalışır; süre Kotlin `Bitmap` tabanına karşı ölçülür. ✔ 2026-12-09: Xiaomi 14T Pro (2407FPN8EG, arm64-v8a) üzerinde ayrı kimlikli (`dev.claudephone.forge`, `forgeSpike` build tipi) spike APK'sı ile **OK (4 tests)**, toplam 0,302 sn; 512x512 -> 128 resize **11 ms**. Günlük uygulama (`dev.claudephone`) kurulumu sırasında dokunulmadı; ölçüm sonrası spike paketleri cihazdan kaldırıldı. (Not: arm64 emülatör AVD'si x86 host'ta boot olamadığı için emülatör yolu bırakıldı; cihaz ölçümü emülatörün yerini aldı.)

Kapı kriteri: `.so` boyutu ve hız kabul edilebilirse P1 kararı, değilse vazgeçme kararı (bu ADR kapatılır).

## P1 kaydı (2026-12-09)
- Üretim bağlaması: **UniFFI 0.29** (el-JNI spike'tan taşındı). Kotlin bağlamaları üretilip repoya alındı
  (`app/src/main/java/uniffi/orion_forge/orion_forge.kt`); çalışma zamanı bağımlılığı **JNA 5.14.0@aar**
  (yeni bağımlılık, bu ADR kapsamında). Hata alanı `message` yerine `detail` (UniFFI Kotlin üretiminde
  `val message` + `override val message` çakışmasını önlemek için).
- Araçlar: `image_transform` (resize/crop/rotate/convert) ve `image_chart` (çubuk grafik) `tools/media`
  altında, `PolicyEngine` arkasında WRITE olarak kayıtlı; girdiler/çıktılar `FileRules` (paylaşılan depolama).
- Grafik: plotters denendi, sayısal taşma panikleri nedeniyle kaldırıldı; chart artık `image` crate'iyle
  elle piksel piksel çiziliyor (font yok).
- Bağlantılar: `ForgeOps` arayüzü + `ForgeBridge` (UniFFI); yeni `Args.doubleList`/`numberArray`.
- Ölçümler: host `cargo test` 15/15; arm64 `.so` **885.792 bayt**; Kotlin birim testleri
  (`ForgeBridgeTest` + `ForgeMediaToolsTest`) yeşil; cihazda (forgeSpike, ayrı kimlik)
  **OK (7 tests) 0,238 sn**, 512px resize **8 ms**. Günlük uygulama kurulum/ölçüm boyunca dokunulmadı.

## P2 kaydı (2026-12-09)
- `doc_create` aracı: ortak blok şeması (title + heading/paragraph/bullet/table/chart) →
  **PDF** (printpdf 0.7, gömülü DejaVu Sans SIL OFL), **DOCX** (elle OOXML), **XLSX** (rust_xlsxwriter 0.8),
  **PPTX** (elle OOXML şablon + slide gruplama). Yeni Rust bağımlılıkları bu ADR kapsamında: printpdf, rust_xlsxwriter, zip, serde_json.
- Grafik blokları PDF/DOCX/PPTX'e görsel, XLSX'e sayı satırları olarak gömülür.
- Ölçümler: host `cargo test` 23/23; arm64 `.so` **4.865.544 bayt** (printpdf/xlsxwriter + font);
  Kotlin birim testleri yeşil; cihazda **OK (8 tests) 0,224 sn** (dört formatın sihirli baytları dahil).
- Bilinen kısıtlar: PDF tek sayfa akışı (200 blokta taşma kesilir), PPTX en yalın şablonla üretilir -
  telefon üzerinde WPS/PowerPoint açılış doğrulaması kullanıcı test listesinde.

## P3 kaydı (2026-12-09)
- `video_assemble` aracı: görsellerden sessiz H.264 MP4 slayt/timelapse (başlık/altyazı bindirme,
  saniye/görüntü ayarı, toplam ≤60 sn). Kodlama Kotlin MediaCodec ile: desteklenen byte-buffer
  formatı (NV12/I420) denenir, olmazsa hızı ayarlanmış Surface girişi. Boyutlar 16'ya hizalı ve
  en az 160x128 (MTK AVC kodlayıcı küçük/uyumsuz boyutta boş IllegalArgumentException ile configure'da düşüyor).
- Çıktı sohbette video kartı olarak görünür (küçük resim + oynat); tıklayınca sistem seçicisiyle açılır
  (cihazda Mi Video ile doğrulandı).
- Ölçümler: host birim testleri yeşil (VideoFrames + forge araçları); cihazda kodlayıcı testi OK
  (1 test) ve sohbetten uçtan uca video üretimi + oynatma doğrulandı.

## P3 anlatım kaydı (2026-12-10)
- `video_assemble` artık isteğe bağlı `narration` metnini **cihaz içi Android TTS** ile WAV'a
  sentezleyip (cümle parçaları, mono 44,1 kHz PCM) AAC ses izi olarak MP4'e mux'lıyor; kredi/anahtar
  gerekmez. Anlatım görselden uzunsa son görsel tutulur (metin kesilmez), toplam üst sınır 60 sn'dir.
- Ölçümler: host birim testleri (WAV ayrıştırma/yeniden örnekleme, plan uzatma, uzun anlatım reddi)
  ve tam suite yeşil; cihazda sessiz + sahte anlatım + **gerçek TTS** instrumented testleri OK
  (3 test; ses izi varlığı `MediaExtractor` ile doğrulandı).

## P4 kaydı (2026-12-09)
- `media_generate_image` aracı (SENSITIVE, onay kartında istem+sağlayıcı+model): kayıtlı sohbet
  sağlayıcılarının anahtarını yeniden kullanır (`MediaProvider` köprüsü, `ToolRegistry` üzerinden).
  İki API biçimi denenir: OpenAI `/images/generations` ve sohbet-tabanlı görsel
  (`/chat/completions` + `modalities:["image","text"]`, OpenRouter/Gemini biçimi); sonuç base64 veya
  URL'den indirilir, `Download/Orion` altına yazılır ve sohbette görsel olarak görünür.
  Anahtarsız sağlayıcı açık `NEEDS_USER` hatası verir.
- Ölçümler: host birim testleri yeşil (sahte taşıma ile chat/images başarı, yedekleme, URL indirme,
  anahtarsız hata, HTTP hatası, özet metni); cihazda uçtan uca çağrı sağlayıcıya ulaştı ve
  **HTTP 402 Insufficient credits** ile açıkça başarısız oldu (OpenRouter hesabında kredi yok) -
  üretim başarısı kredi yüklenince tekrar doğrulanacak.

## P5 kaydı (2026-12-09) + sağlayıcı zinciri
- `media_generate_video` (SENSITIVE submit) + `media_video_status` (READ yoklama/indirme):
  OpenRouter videos ve Sora tarzı iki biçim; iş kaydı süreç belleğinde tutulur, bitince MP4
  `Download/Orion` altına iner ve sohbette video kartı olur.
- **Sağlayıcı zinciri** (Mika model-grubu failover deseninden): görsel ve video araçları, açık
  seçim yoksa anahtarı olan sağlayıcıları kayıt sırasıyla dener; ilk hata (kredi/5xx/ağ) sıradakine
  geçirir, açık seçimde yalnız o sağlayıcı denenir. Hiçbirinde anahtar yoksa `NEEDS_USER`.
- Ölçümler: host birim testleri yeşil (submit/yoklama/indirme + zincir yedekleme + anahtarsız hata);
  cihazda açık OpenRouter video isteği **HTTP 402 Insufficient credits** ile açıkça başarısız oldu -
  üretim başarısı kredi yüklenince doğrulanacak. Sessiz slayt videosu (P3) yerel olarak çalışıyor.

## P5 sağlayıcı ince ayarı (2026-12-10)
- `MediaProviderHealth` (süreç içi): tür bazında son başarılı sağlayıcı sticky olur; başarısızlık
  üssel backoff (30 sn → 5 dk tavan) ile cooldown'a sokar, başarı sayaçları sıfırlar. Durum süreç
  ölümüyle kaybolur (video iş kayıtlarıyla aynı ömür).
- Sıralama (`orderedMediaProviders`): açık seçim yalnız; yoksa cooldown'dakiler sonda, sticky önce,
  sonra `MediaProvider.priority` (büyük önce, varsayılan 0 = kayıtlı sıra), anahtarlılar anahtarsızlardan
  önce. Aynı sıralama görsel/video/embedding araçlarında ve onay özetlerinde uygulanır.
- Maliyet-first ertelendi: `ProviderSpec`'te fiyat verisi yok; kaynak eklenmeden maliyet sıralaması yapılmaz.
- Ölçümler: host birim testleri yeşil (sıralama/backoff/sticky + üç araçta entegrasyon: sticky kazanan
  ertesi çağrıda önce denenir, cooldown'daki sağlayıcı sağlıklı olanın arkasına düşer) ve tam suite yeşil.
  Cihazda üretim başarısı hâlâ krediye bağlı (HTTP 402) olduğu için sıralamanın canlı davranışı doğrulanmadı.

## B2 kaydı (2026-12-09)
- `data_summary` (CSV/TSV/XLSX tablo özeti + JSONL günlük özeti), `archive_create` / `archive_extract`
  (ZIP + elle yazılmış TAR, yol aşımı korumalı), `file_hashes` (SHA-256 + yinelenen grupları).
  XLSX okuma elle zip/XML ayrıştırmasıyla yapılır (paylaşılan dizeler, ilk sayfa).
- Ölçümler: host Rust testleri 33/33; Kotlin birim testleri yeşil; cihazda data özeti, zip oluşturma,
  sohbette dosya kartı ve karta dokununca sistem seçicisiyle açma doğrulandı.

## B3 kaydı (2026-12-09)
- Self-coding diff yardımcıları: `diff_create` (iki metin arası unified diff),
  `diff_check` (kuru çalışma raporu), `diff_apply` (bağlam doğrulamalı uygulama; oluştur/sil destekli,
  hedefler paylaşılan depolama dışına çıkamaz). Çekirdek Rust'ta (`diff.rs`: LCS üretimi 3 bağlamla,
  satır sonu işareti dahil ayrıştırma/uygulama).
- Ölçümler: host Rust testleri 40/40; Kotlin birim testleri yeşil (diff üretimi, uygulama yazımı,
  aşım reddi forge çağrılmadan); cihazda OK (10 test) ve sohbetten diff_create + diff_apply
  uçtan uca doğrulandı (a.txt içeriği TWO olarak değişti).

## B4 kaydı (2026-12-10)
- `memory_search_semantic`: uzak sağlayıcı embedding'leri (kayıtlı zincirden ilk uygun sağlayıcı;
  varsayılan model bulunamazsa açıkça `model` istenir), süreç içi önbellek (model+id+metin hash),
  32'şerlik toplu gömme, cosine sıralama. Kapsam yalnız açık kullanıcı bellekleri (en fazla 100 kayıt);
  kalıcı indeks yok (v1). SENSITIVE: metinler sağlayıcıya gittiği için her arama onaylanır.
- Ölçümler: host birim testleri yeşil (sıralama, önbellek tekrar çağrısız, anahtarsız NEEDS_USER,
  HTTP hatası, boş bellek); cihazda "panda habitat" sorgusu kaydedilmiş belleği **0,359** benzerlikle buldu.
- **Ekran belleği uzantısı** (2026-12-10): `screen_memory_search_semantic`, B4 ile aynı embedding
  zincirini (ortak `EmbeddingRanker`, süreç içi önbellek, sticky/cooldown) son 30 günün en fazla 200
  ekran kaydına uygular; sonuçlar tarih/uygulama üstverisi ve skorla, untrusted zarfında döner.
  SENSITIVE. Cihazda doğrulandı: forge üzerinde MCP çağrısı OpenRouter embeddings ile skorlu
  sonuçlar döndürdü (en yakın ~0,20); test sonrası günlük uygulama geri açıldı.

## B1 kaydı (2026-12-10) — ekran ağacı diff'i
- `ScreenDiff`: iki okuma stabil id'lerle eşlenir (yinelenen id'lerde oluşum sırası);
  eşleşen ama değişen öğe `~`, yeni id `+`, kaybolan id `-` olarak render edilir (parola
  maskeleme `ScreenRender.line` üzerinden korunur). `ScreenSession.after()` aynı paket ve
  ekranda tam ekran yerine diff döner; uygulama değişimi, gizli-öğe kararı, kör okuma ve
  yalnız sıra değişiminde tam ekrana düşülür. Amaç bağlam token'ını küçültmek (B1 gerekçesi).
- Ölçümler: host birim testleri yeşil (diff eşleme, budama, maskeleme; 100 öğede tek
  değişiklikte diff metni tam ekranın dörtte birinden küçük — testte kilitli) ve tam suite
  yeşil; cihazda yeni forge build'i kurulup duman testi OK (3 test).
- Cihazda doğrulandı (2026-12-10, test 23): forge erişilebilirlik servisi etkinleştirilip
  phone-mcp üzerinden `screen_read` (53 öğe) + iki `screen_swipe` koşuldu. Değişimsiz
  kaydırma `changes +0 ~0 -0 (no element changes)` / NO_CHANGE, içerik kaydırma
  `changes +33 ~0 -33` başlıklı `+`/`-` satırlı diff döndü. Test sonrası a11y ayarı geri
  alındı, forge durduruldu ve günlük uygulama (`dev.claudephone`) yeniden açıldı.
- **Set-of-marks** (`screen_capture marks=true`): son okumadaki eylem öğelerine (tıklanabilir,
  düzenlenebilir, kaydırılabilir, işaretlenebilir; en çok 60) ekran görüntüsü üzerinde id etiketli
  kırmızı kutular çizilir; bölge kırpma ve ölçekleme geometrisi saf fonksiyonda hesaplanır, aynı
  kutu tek kez işaretlenir. Arka plan ekran karelerinde işaret çizilmez (başlıkta belirtilir).
  Cihazda doğrulandı (2026-12-10): forge sohbet ekranında 24 kutu doğru hizalanmış göründü ve
  başlık `24 elements are boxed and labelled with their screen_read ids` döndü; test sonrası
  cihaz durumu geri yüklendi (günlük uygulama + kendi a11y servisi etkin).
- **Perceptual-hash dedup** (`screen_capture`): 8x8 blok-ortalama hash'i (saf Kotlin) + ağaç
  parmak izi birlikte aynı ekranı gösteriyorsa ve son capture 60 sn içindeyse görsel tekrar
  gönderilmez, kısa “unchanged” metni döner; `fresh=true` her zaman gönderir, `marks=true`
  dedup'ı atlar. Muhafazakâr pencere bilinçli: bağlam sıkıştırmasında eski görselin düşmesi
  riskini sınırlar. Cihazda doğrulandı (2026-12-10): ardışık iki capture'da ikincisi görselsiz
  “Screenshot unchanged since the last capture” döndü, `fresh=true` görseli geri getirdi;
  test sonrası cihaz durumu geri yüklendi.

## Cihazda doğrulanacak
- 14T Pro'da `loadLibrary("orion_forge")` + ping + 12 MP JPEG'de resize süresi ve bellek.
- `.so` stripped boyutu; APK toplam boyutuna etkisi.

## Reddedilen
- **Baştan UniFFI:** bağlama üretimi toolchain + kod üretimi ister; spike'ın amacı ölçüm, tip güvenliği değil.
- **Rust CLI binary / napi addon:** değerlendirildi (2026-12-09); motorun doğrudan Rust çağırması yerine yalnız Kotlin/JNI üzerinden gitme kararı verildi - tüm çağrılar `PolicyEngine` arkasında kalır.
- **Kotlin-only:** görsel işleme ADR-0007'nin açıkça izin verdiği alan; ölçüm öncesi reddetmek de erken olurdu.
