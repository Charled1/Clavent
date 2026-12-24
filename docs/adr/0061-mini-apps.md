# ADR-0061: Mini uygulamalar (ajanın yazdığı web uygulamaları, tek köprü)

Tarih: 2026-12-12 — Durum: **kabul** (yön 2026-12-11, açık sorular 2026-12-13 kullanıcı kararıyla kapandı)

## Bağlam
PLAN.md §8, mini uygulamaları proot'ta `~/apps/<ad>/` altında ve WebView sekmesinde tarif ediyor (PLAN.md:207).
Proot ağır ve pil yiyor; ayrıca ikinci bir çalışma ortamı PolicyEngine'in yanında yeni kapı açar.
Kullanıcı 2026-12-11'de şu yönü onayladı: ajan HTML/CSS/JS yazar, Orion WebView'da açar, cihaz yetenekleri
tek bir köprüden mevcut phone-mcp araçlarına gider; proot yok, yeni JS/Rust çalışma zamanı yok.

Mevcut parçalar:
- `ChartTab` WebView'ı yerel içerik + `blockNetworkLoads` + `shouldInterceptRequest` beyaz listesiyle çalışıyor
  (ChartTab.kt:60, 87–97) — mini uygulama çalıştırıcısının şablonu.
- `BrowserActivity` yalnız http(s) açar, dosya erişimi kapalı, JS köprüsü yok (BrowserActivity.kt:85–99) — kullanılmaz.
- Uygulamada `addJavascriptInterface`, `WebViewAssetLoader`, `WebMessagePort` kullanımı yok.
- `McpHandler.call(name, args)` pause → dry-run → `policy.check` → tekrar koruması → çalıştırma yolunu izler (McpHandler.kt:151–184).
- Ajanın yazabildiği yer `files/home` (workspace: `files/home/workspace`); veri dizininin geri kalanı motor dosya
  koruyucusunca reddedilir (DshApprovals.kt:370–375).

## Karar
1. **Depolama.** Kurulu uygulamalar `files/apps/<id>/` altında: `index.html`, varlıklar, `manifest.json`,
   `versions/` (son 3 sürüm), `kv.json`, `log.txt`. Bu dizin `DshApprovals.protectedPaths`'e eklenir; yalnız
   phone-mcp araçları yazar ve okur. Ajan uygulamayı `files/home/workspace/apps/<id>/` içinde geliştirir.
2. **Kurulum.** `miniapp_install` (SENSITIVE) workspace'teki kaynağı doğrular ve kopyalar. Doğrulananlar:
   id regex'i, yol kaçışı (zip-slip benzeri), `index.html` varlığı, manifest şeması, bilinen ve DANGEROUS olmayan
   araçlar, `internal` grubu yasak, kotalar. Onay kartında uygulama adı, istenen araçlar risk gruplarıyla
   (Okur / Değiştirir / Dışarı gönderir), izinli hostlar ve boyut görünür. Güncelleme aynı araçla yapılır,
   `expectedVersion` ile çakışma kontrolü var; önceki sürüm `versions/`'a gider, tek dokunuşla geri alınır.
3. **Köken.** İçerik `https://<id>.miniapp.orion.local/` sentetik kökeninden `shouldInterceptRequest` ile servis
   edilir, yol normalize edilir ve uygulamanın dizinine hapsedilir. `allowFileAccess=false`,
   `allowContentAccess=false`, `file://` yok. Yeni bağımlılık yok (androidx.webkit kullanılmaz).
4. **Ağ (v1'de var, kullanıcı kararı 2026-12-13).** Ağ yalnız manifestte beyan edilen hostlara açılır;
   beyan yoksa `blockNetworkLoads = true` kalır.
   - **Beyan.** `manifest.network.hosts`: en çok 10 tam host adı. Yalnız `https`, joker yok, IP literal yok,
     `localhost`/özel ağ/`.local`/`orion.local` yok (`McpUrls` doğrulamasıyla aynı kurallar,
     `allowLiteralPrivate=false`). Geçersiz beyanda kurulum reddedilir.
   - **Uygulama (iki katman).** (a) `shouldInterceptRequest`: kendi kökeni → dosyadan servis; beyanlı host +
     https → yüklemeye izin; diğer her şey → boş 403. (b) Servis edilen HTML'e yanıt başlığı olarak CSP eklenir:
     `default-src 'self'; script-src 'self' 'unsafe-inline'; connect-src 'self' https://<host>…;
     img-src 'self' data: https://<host>…; style-src 'self' 'unsafe-inline'; frame-src 'none'; form-action 'self';
     base-uri 'none'`. CSP gereklidir çünkü `shouldInterceptRequest` WebSocket'i ve POST gövdesini görmez;
     başlık bizden geldiği için sayfa onu gevşetemez (meta etiketi yalnız daraltır). **Uzak betik yok:** kod yalnız
     kurulumda incelenen dosyalardan gelir, ağdan kod yüklenemez.
   - **Yan kanallar.** Köprü kütüphanesi uygulama betiklerinden önce `RTCPeerConnection` ve benzerlerini kaldırır;
     `onPermissionRequest` her zaman reddeder; bu WebView'da üçüncü taraf çerez kapalı
     (`setAcceptThirdPartyCookies(false)`), böylece Orion tarayıcısındaki oturumlar mini uygulamaya taşınmaz.
     Üst düzey dış linkler sistem tarayıcısına gider (`shouldOverrideUrlLoading`).
   - **Onay.** Ağ "Dışarı gönderir" yeteneğidir. Kurulum/izin kartında hostlar bu grupta listelenir; uygulama hem
     veri okuyan araç hem ağ istiyorsa kırmızı uyarı: "Okuduğu bilgiyi bu adreslere gönderebilir". Ağ isteyen
     kurulum/güncelleme `TaskCalls.Outward` ile işaretlenir, yani sohbet matrisi geçerli (Sor: kart, Otonom: her
     zaman kart, Tam onay: kart yok). Kurulum onayı o hostlar için kullanıcının açık iznidir; istek başına kart
     yoktur (eşzamanlı yakalayıcıda kart beklenemez). Güncellemede host listesi değişirse yeni inceleme zorunlu.
     Uygulama ayarlarında "Ağ erişimi" anahtarı var; kapalıyken (veya uygulama başına "Her zaman sor" açıkken)
     ağ tamamen kapanır.
   - **Kayıt.** Audit'e yalnız host ve istek sayısı yazılır (yol, sorgu, gövde yazılmaz; kural 6). Ağdan gelen
     veri güvenilmeyen girdidir; uygulama onu `orion.call`'a verse bile çağrı yine PolicyEngine'den geçer.
5. **Köprü.** `addJavascriptInterface` yok. Platform `WebMessagePort` (minSdk 29) yalnız uygulamanın kendi kökenine
   bağlanır; sayfaya tek bir `orion.call(tool, args) → Promise` sağlayan küçük bir kütüphane enjekte edilir.
   Kotlin tarafı her çağrıda şunları uygular:
   - araç manifestte olmalı, `McpHandler`'da olmalı, risk DANGEROUS değil, grup `internal` değil;
   - uygulama başına aynı anda tek çağrı, 10/dk ve 100/saat sınırı;
   - çağrı `McpHandler.call` üzerinden gider (PolicyEngine, Hardline, audit, pause aynen). `TaskCalls.Grant`
     KULLANILMAZ (grant kullanıcıya sormaz). Yeni `TaskCalls.MiniApp(id, name)` bağlam öğesi onay kartı
     başlığını "Mini uygulama · <ad>: <fiil>" yapar.
   - Dışarıya giden araçlar `TaskCalls.Outward` ile işaretlenir; onay matrisi sohbetle aynıdır (Sor: kart,
     Otonom: dışarıya giden her zaman kart, Tam onay: kart yok; uygulama başına açık "Sor" kuralı her zaman kart).
6. **Sonuçlar.** Araç sonuçları sayfaya veri (JSON) olarak döner. Ajanın uygulamadan geri okuduğu her şey
   (log, depolama, sayfa metni) `untrusted()` sarmalında döner; ajanın yazdığı HTML de güvenilmeyen girdi sayılır.
7. **Kotalar.** Varlıklar ≤ 2 MB / 200 dosya, KV ≤ 256 KB, log ≤ 64 KB (döner). Aşımda kurulum reddedilir veya
   yazma hata döner; uygulama çökmez.
8. **Arka plan.** Mini uygulama kendi zamanlayıcısını kuramaz. Arka plan işi mevcut konektörlerle (ADR-0004,
   `connector_save`) yapılır; konektör adımı uygulamanın KV'sine `miniapp_kv_set` ile yazabilir.
9. **Ajan araçları** (grup `miniapp`, CRUD simetrisi):

   | Araç | Risk | Argümanlar |
   |---|---|---|
   | `miniapp_list` | READ | — |
   | `miniapp_inspect` | READ | `name` |
   | `miniapp_install` | SENSITIVE | `name`, `source`, `expectedVersion?` |
   | `miniapp_open` | WRITE | `name` |
   | `miniapp_rollback` | SENSITIVE | `name`, `version` |
   | `miniapp_delete` | SENSITIVE | `name` |
   | `miniapp_logs` | READ | `name`, `lines` |
   | `miniapp_storage_clear` | SENSITIVE | `name` |
   | `miniapp_kv_get` / `miniapp_kv_set` | READ / WRITE | `name`, `key`, `value?` |

10. **Arayüz.** Yeni hedef "Uygulamalarım": liste, boş durum (örnek istemler + "Her telefon işlemi yine onay
    kartından geçer"), kurulum ve izin inceleme sayfası, çalıştırıcı çerçevesi (ad, "Orion yaptı" rozeti, yetenek
    çipi, yenile, durdur, ⋯), uygulama ayarları (araç izinleri, depolama, sürümler, loglar, sil), hata durumları
    (geçersiz manifest, izin reddi, köprü yok). Görsel yön: C + B birleşimi
    (`reports/mini-uygulama-taslak-4.html`; turlar 1–3 aynı klasörde). Tüm metinler tr+en.

## Sonuçlar
- Artı: proot yok, ek çalışma zamanı yok, PolicyEngine tek kapı olarak kalır, uygulamalar sürümlü ve geri alınabilir.
- Eksi: WebMessagePort tabanlı köprü elle yazılır ve test edilmesi gerekir. Ağ açık olduğu için veri okuyan bir
  uygulama okuduğunu beyanlı hostlara gönderebilir; bu risk kurulum kartındaki kırmızı uyarı, host beyanı ve
  CSP ile sınırlanır, sıfırlanmaz.
- Testler: host beyanı doğrulaması (joker, IP, özel ağ, http reddi), yakalayıcı izin/ret tablosu, CSP başlığı
  içeriği, köprü kütüphanesinin `RTCPeerConnection` kaldırması, Outward işaretinin ağ isteyen kurulumda varlığı.
- PLAN.md §8 bu ADR'ye göre güncellenir (proot yerine `files/apps`).

## Kullanıcı kararları (2026-12-13)
1. Tam onay modu mini uygulama çağrılarını da kapsar (sohbetle aynı matris). **Evet.**
2. Sürüm geçmişi: **3.**
3. v1'de ağ: **var**, manifest host beyaz listesiyle (Karar 4).
4. Kotalar (2 MB / 200 dosya / 256 KB / 64 KB): **uygun.**
5. Görsel yön: **C + B birleşimi** (`reports/mini-uygulama-taslak-4.html`).

## Ek (2026-12-15): manifestte isteğe bağlı açıklama ve ikon

Manifest şemasına iki isteğe bağlı alan eklendi (geriye dönük uyumlu; eski manifestler boş varsayılanla açılır):

- `description`: Uygulamalar ekranında uygulama adının altında tek satır görünür (en çok 120 karakter).
  Beyan yoksa satırda araç özeti görünür; satır hiçbir zaman boş kalmaz.
- `icon`: karo glifi anahtarı (`MiniAppManifests.ICON_KEYS` kümesinden biri; bilinmeyen anahtar kurulumda
  reddedilir). Beyan yoksa karo, uygulama adının ilk harfini gösterir (eski davranış).

Bu ek, ROADMAP "Bugün/Uygulamalar: mini uygulama ikon/açıklama" işidir. Stil dosyası gerekmez; ikonlar
uygulamanın kendi `CpIcons` kümesinden seçilir, yeni bağımlılık yoktur.

## Alternatifler
- **Proot + yerel sunucu (PLAN.md §8 eski hali):** ağır, pil, ikinci kapı. Reddedildi.
- **Rust çekirdek + QuickJS/Rhai/wasmtime (Gemini önerisi):** yeni bağımlılık ve PolicyEngine yanında ikinci kapı;
  WebView zaten JS motoru. Reddedildi.
- **`addJavascriptInterface`:** tüm çerçevelere ve yönlendirilen sayfalara açılır; reddedildi, WebMessagePort tercih edildi.
- **androidx.webkit (WebViewAssetLoader):** temiz ama yeni bağımlılık; ChartTab deseni yeterli.
