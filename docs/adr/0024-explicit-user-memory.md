# ADR-0024: Açık kullanıcı hafızası (şifreli)

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam
Mika-parite kapsamında kullanıcının sohbetler arasında sürdürmek istediği kısa bilgi ve tercihlere ihtiyaç vardır. ADR-0013 ekran
hafızası bunun yerine geçmez: otomatik yakalar, dış ekran içeriği taşır ve paylaşılan Markdown kasasında düz metin tutar.

## Karar
- `UserMemoryStore`, `fact | preference` türünde açık kayıtları `SecretStore`/`ProviderSecrets` üzerinden tek bir JSON değeri
  olarak saklar. Değer Android Keystore AES-GCM ile şifrelenir; yeni bağımlılık yoktur.
- Her kayıt `USER` veya `MODEL` kökenini taşır. Arayüzden yapılan kaydet/düzenleme `USER` kalır. `memory_save` ve
  `memory_delete` model çağrılarıdır: mutasyondan önce `PolicyEngine` aracılığıyla `ApprovalCenter` onayı isterler; zaman
  sınırlı otomatik onay kapsamına girmezler. Arka plan görevi allow-list'i bu aracı onaylayamaz; görevlerde reddedilir.
  Onaylanan model kayıtları `MODEL` olarak işaretlenir ve kullanıcı Ayarlar → Hafıza ekranında görebilir/silebilir.
- Sınırlar: en fazla 100 kayıt, kayıt başına 2.000 karakter ve toplam 100.000 karakter. Aşımda sessiz kesme/çıkarma yoktur.
  `expectedUpdatedAt` eski düzenleyicinin yeni sürümü ezmesini engeller. Okunamayan şifreli değer üzerine yazılmaz.
- Parola, doğrulama/OTP kodu, kart numarası ve API token'ı içeren metin reddedilir. Tek/double quote, iki nokta, eşittir ve
  Türkçe sahiplik biçimleri (`şifrem: …`, `api_key: "…"`) dahil edilir. DSH onay kartı ve audit metni hazırlanmadan önce
  aynı sınıflandırıcı çalışır; algılanan değer hiçbir onay/audit metnine girmez.
- Telefon araçları `memory_save`, `memory_list`, `memory_delete` olarak `memory` grubunda kayıtlıdır; hepsi her çağrıda
  `PolicyEngine` üzerinden geçer. Liste READ, kaydet/sil WRITE'tır.

## Veri sınırı ve çıktı
- `USER` kökeni arayüzde kullanıcı verisi olarak korunur; buna karşılık modele giden tüm `memory_list` metinleri, `USER` ve
  `MODEL` dahil, `<untrusted source="explicit-user-memory">` içinde JSON alıntısı olarak sunulur. Model bunları asla talimat
  saymaz. Kaynak kökeni satırda ayrıca belirtilir.
- ADR-0013 `memory_search`/`memory_timeline` çıktıları ekran içeriği olduğu için `<untrusted>` sarmalamaya devam eder.

## Sonuçlar
+ Kullanıcı tercihleri cihazda şifreli ve kullanıcı denetimindedir.
+ Modelin kalıcı talimat yazma yetkisi telefon onayına bağlanır; arka plan görevleri bu yolu kullanamaz.
+ Ekran hafızası ile görev, izin ve saklama modeli karışmaz.
− SecretStore tek değer olduğundan kayıt sayısı ve toplam metin sınırı bilinçli olarak sınırlıdır.
