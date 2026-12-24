# ADR-0076: Anahtarsız API servisleri ve ajan yönetimli spor kaynakları

Tarih: 2026-12-16 · Durum: kabul (kullanıcı kararı, 2026-12-16) · ADR-0067'yi değiştirir

## Bağlam

Kullanıcı kararı (2026-12-16): uygulama kazınmış (scraped) bir spor kaynağı göndermez; bunun yerine ajan,
kullanıcının seçtiği herkese açık spor veri servislerini kendisi bağlar. Böylece dağıtım riski (sağlayıcı
şartları, gömülü anahtar) ADR-0067'de zaten kapatılmış olur. İki engel vardı:

1. ADR-0067 kasası yalnız anahtarlı servis biliyordu (`query`/`header`). Anahtar istemeyen herkese açık
   spor API'leri de (çoğu resmî olmayan uçtan türemiş herkese açık JSON uçları gibi) kasadan geçemiyordu.
2. Spor kaynağı seçimi yalnız hazır `live-football-api` anahtarına bağlıydı; basketbol/voleybol katalogda
   vardı ama kaynağı yoktu. Ajan hangi ucu hangi lige eşleyeceğini söyleyemiyordu.

## Karar

### 1. Anahtarsız servis: `"auth": {"type":"none"}`

- Yeni üçüncü auth biçimi: `AuthStyle.None`, seri adı `"none"`. Nesne yalnız `type` taşır; `name` alanı
  yoktur, varsa katı çözücü reddeder. Yürütücü hiçbir şey eklemez (sorgu çifti de başlık da yok) ve
  `NO_KEY` denetimi bu biçim için atlanır.
- §3 kurallarının **tamamı aynen kalır**: yalnız https, yalnız 443, IP literali ve localhost yasak, yalnız
  GET uçları, tipli parametreler ve desenler, günlük tavan ve en kısa aralık, hata gövdesinin reddi,
  `<untrusted>` sarmalı, yönlendirme reddi, genel adres denetimi. Anahtarsızlık hiçbir kuralı gevşetmez;
  ağa çıkış noktası hâlâ tek `ApiExecutor`'dır.
- **Onay değişmez:** anahtarsız bir servisin host'u da ilk kez eklendiğinde kullanıcının tek onay kartını
  ister (`api_service_propose`, `AutoPolicy.CARD_REQUIRED`). Yeni bir dışa giden host veri sızdırma
  yüzeyidir; anahtarın olmaması bu riski kaldırmaz. Kartın modu mevcut kurallara uyar (para hareketi
  değildir): Otonom'da kart çıkar, Tam onayda sessiz geçer, Sor'da sorulur. Onaylanan host'a sonradan
  eklenen eşlemeler yeni host eklemez, bu yüzden kart istemez (aşağıya bak).
- `api_services` çıktısı anahtarsız serviste `key=not needed` yazar. Ayarlar › API anahtarları anahtar
  alanı göstermez; durum hapı "anahtar gerekmez" olur.

### 2. Spor kaynağı eşlemeleri uygulama-yerel veridir

- Bir `SportsSourceMapping`: servis kimliği (kasadaki etkin bir servis), spor, lig bağlaması (katalogdaki
  mevcut lig kimliği **veya** görünen adlı yeni özel lig), yetenek bağlamaları (`games(day)`, `standings`,
  `summary(gameId)`, `teams`) ve alan eşlemesi.
- Alan eşlemesi küçük ve güvenli bir yol sözdizimidir: nokta anahtarlar, `[n]`, `[*]`. Betik yoktur.
  Hedef alanlar katalogda sabittir (maç kimliği, takım adları/kısaltmaları, skorlar, durum, başlama,
  saat/dakika; puan durumu satırları; takım satırları). Durum değeri listelerle eşlenir
  (canlı/son/fikstür). Bilinmeyen hedef alan, geçersiz yol ve sınır aşımı reddedilir.
- Sabit parametreler yalnız `{date:yyyyMMdd}`, `{date:yyyy-MM-dd}` ve özet için `{gameId}` yer tutucusunu
  kullanabilir; değerler yine uç tanımındaki tipli parametre kurallarıyla doğrulanır. Parametre ajandan
  gelmez; eşleme yereldir ve yürütücüden geçer (günlük tavan/geç aralık uygulanır).
- Eşlemeler Room'da değildir: sürümlü JSON olarak spor tercihlerinde (`source_mappings.v1`) durur; şema
  değişikliği ve migration gerekmez. Bozuk kayıt boş liste gibi okunur (asla uydurma veri üretilmez).
- Ajan eşlemeyi **kartsız** oluşturabilir, değiştirebilir ve silebilir (`sports_source_list` READ/AUTO_OK,
  `sports_source_set`/`sports_source_remove` WRITE/AUTO_OK). Bu araçlar kasa tanımını, anahtarı veya limiti
  asla değiştirmez; yalnız yerel eşlemeyi yazar. Her ekleme/değiştirme/silme audit log'a gider (yanıt
  gövdesi yazılmaz). Kullanıcı Spor ayarlarında "Bağlı kaynaklar" listesinden eşlemeleri görür ve siler.
- `sports_source_set` doğruladıktan sonra **bir** deneme (dry-run) çağrısı yapar ve sonucunu söyler
  (kaç maç ayrıştı, örnek satır). Böylece ajan yolları okuyup düzeltebilir. Çağrı başarısızsa eşleme
  yazılmaz.

### 3. Kaynak seçimi

- `VaultMappedSource : SportsSource`, `LiveFootballSource` gibi önbellekler (maçlar gün başına 10 dk,
  puan durumu/takımlar) ve `${sport}` için açık hata verir; sahte veri üretmez.
- `SourceRouter` önceliği: eşlemenin bağlı olduğu lig için eşlenmiş kaynak **kazanır**; futbol ligi için
  hazır `live-football-api` (anahtarı varsa) varsayılandır. Basketbol/volleybol, katalogdaki liglerine
  (ör. `nba`, `tvf.efeler`) ya da özel lige eşlenerek kapsanabilir hâle gelir.
- Uygulama kazınmış hiçbir kaynak göndermez; sağlayıcının şartlarından kullanıcı sorumludur. Gömülü
  beceri (`spor-kaynagi`) bunu ajana söyler ve örneklerde kurgusal host kullanır; hiçbir ticari
  sağlayıcıyı adlandırmaz.

## Tehdit modeli eklemeleri

- **Anahtarsız host ekleme:** onay kartı host'u belirgin gösterir; §3 allowlist'i (https/443/IP yasağı/
  genel adres/yönlendirme yok) anahtarsız servisler için de aynen geçerlidir.
- **Eşleme yoluyla çıkarım:** yol sözdizimi sınırlıdır (anahtar/dizin/wildcard), betik ve dinamik anahtar
  yoktur; hedef alanlar allowlist'lidir; boyutlar sınırlıdır. Eşleme yalnız önceden onaylanmış host'a
  gider; parametreler mevcut uç tanımı kolu olmadan geçemez.
- **Kredi/kota:** eşlenmiş kaynak da yürütücüden geçtiği için günlük tavan + en kısa aralık + Retry-After
  uygulanır; deneme çağrısı da sayılır.

## Sonuçlar

- Artı: anahtarsız herkese açık spor API'leri artık (basketbol dâhil) kasanın koruma kurallarıyla
  bağlanabilir; ajan eşlemeyi kendi başına kurup düzeltebilir; kullanıcı her değişikliği audit'te ve
  Spor ayarlarında görüp silebilir.
- Eksi: eşleme kalitesi sağlayıcı JSON'una bağlıdır; yollar değişirse eşleme sessizce boş döner —
  bu yüzden deneme özeti ve açık hatalar şarttır. Anahtarsız servisler de günlük tavana tabidir; ücretsiz
  sağlayıcılar bunu dolu tutabilir.
- Risk: onay kartı gösterildikten sonra bile kullanıcı onayı host'a güvendir; ADR-0067'deki DNS rebinding
  kalıntı riski aynen kabul edilir.
