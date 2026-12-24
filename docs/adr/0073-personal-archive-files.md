# ADR-0073: Kişisel arşiv dosyaları (fotoğraf/PDF/fiş indeksi)

**Durum:** Kabul · **Tarih:** 2026-12-14

## Karar
- Kullanıcı açarsa (varsayılan **kapalı**; `settings/AppSettings.kt`, anahtar yokken de tarama yok) telefon,
  kullanıcının seçtiği kaynaklardaki kendi dosyalarını cihazda indeksler: Camera/Screenshots galeri
  kovaları ve/veya SAF ile seçilen bir PDF klasörü. Kaynak seçilmeden hiçbir şey taranmaz; kaynak
  kaldırılınca girdileri bir sonraki geçişte düşer.
- İndeks: uygulama özeli `archive-files/index.json` (Room şeması değil; silme bütün dosyayı götürür).
  Girdi: uri, başlık, tür (photo/pdf/receipt), tarih, dosya parmak izi (modified+size), en çok 4000
  karakter metin, yol, embedding alanı (bkz. Güvenlik). Artımlı: parmak izi eşleşen dosya yeniden
  okunmaz; kaybolan dosyanın girdisi silinir.
- Metin çıkarma cihazda: fotoğraflar ML Kit OCR (ADR-0021), PDF'ler ilk 3 sayfanın render + OCR'ı
  (`document_text` ile aynı `PdfPages`). Fiş türü salt sezgiseldir: TOPLAM/TOTAL/KDV/FİŞ + para birimi
  tutarı (ya da güçlü toplam sözcüğü + tarih + ondalıklı tutar).
- Çalışma: keep-alive heartbeat'inde 30 dk'da bir, yalnızca **şarjda veya cihaz boşken**; ayar
  sayfasından kaynak seçimi anında bir geçiş de başlar. WorkManager bağımlılığı yoktur (ADR-0069).
- Arama: arşiv sayfası mevcut kaynaklarla birlikte bu indeksi de arar (fotoğraf/belge/fiş grupları,
  dokununca ACTION_VIEW). Ajan aracı `archive_search` (READ, `AutoPolicy.AUTO_OK`) aynı indeksi arar;
  sonuçlar `<untrusted source="archive">` içindedir.

## Güvenlik notları
- İndeks cihazda kalır; çıkarılan metin loglanmaz. Bu yüzden arka plan geçişi uzak embedding
  sağlayıcısına metin göndermez: yazılımda yerel embedding modeli henüz yoktur, alan hazır durur ve
  yalnızca yerel bir embedder verildiğinde dolar. Uzak embedding, metni cihazdan çıkardığı için bu
  özelliğe sessizce bağlanamaz (bkz. `screen_memory_search_semantic`'in SENSITIVE oluşu).
- Finans uygulaması ekran görüntüleri ekran hafızasındaki kurallarla zaten yazılmaz; burada indekslenen
  dosyalar kullanıcının kendi galeri/PDF dosyalarıdır ve yalnızca kullanıcı seçtiği kovalar/klasör
  taranır. "Arşiv indeksini sil" yalnızca indeksi siler, dosyaları değil.
- Ajan bu özelliği açamaz, kaynak seçemez veya indeksi silemez: bunlar yalnızca Ayarlar'dadır.
