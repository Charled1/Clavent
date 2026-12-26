# ADR-0124: Karşılama, ücretsiz ilk servis ve gerçek ekranın üstünde tur

**Durum:** Kabul · **Tarih:** 2026-12-26

## Bağlam
Kullanıcı: "ilk kurulum adımı daha kolaylaştırılmış, hiç bilgisiz biri bile nasıl yapacağını anlayabilmeli; bir kişi nasıl
model ekleyeceğini bile bilmiyor olabilir". Eski ilk açılış, Shizuku ve model servisi gibi sözlerle dolu üç adımlık bir
listeydi; tur, sohbetin üstünde duran dört yazılı karttı.

## Karar
- Kurulu bir servisi olmayan yeni kullanıcı `WelcomeScreen` görür: uyanış, tek soru (yalnız konuşma / telefonu da kullanma),
  servis, anahtar, ilk iş. Eski `SetupScreen` "Kurulumu biliyorum" ile bir dokunuş uzaktadır; Shizuku ve erişilebilirlik
  yalnız "Telefonumu da kullan" diyene gösterilir.
- Önerilen ilk servis Google Gemini'dir: Google hesabıyla ücretsiz başlar, Türkiye'de açıktır, OpenAI uyumlu ucu araç
  çağırmayı destekler. Ücretsiz kullanımda yazılanların ürün geliştirmede kullanılabildiği ve 18 yaş koşulu sayfada yazar.
  Hangi modellerin denendiği `FirstModel` içindedir; liste servisten sorulur, araç kullanabildiği görülen ilk model seçilir.
- Anahtar gerçekten denenmeden kaydedilmez, kaydedilmiş duruma (`Bundle`) ve günlüğe yazılmaz. Pano yalnız "Yapıştır" ile
  okunur. İlk selamı modelin kendisi, uygulamanın motoru üzerinden söyler.
- Tur (`AppTour`, `TourLight`) gerçek ekranın üstünde bir ışıktır. Artı, yüz, menü ve ayarlar düğmesi gerçekten çalışır; yazı
  alanı ve mikrofon yalnız gösterilir; onay ve durdurma zararsız örneklerdir. "Turu bitir" hep vardır.
- Uygulama her zaman koyu zeminle açılır (`Theme.Clavent.Main`); uyanış aynı zeminden başlar.

## Sonuç
Yeni bağımlılık yok. Kurulu olanlar karşılamayı görmez; turu Ayarlar › Hakkında'dan yeniden açabilir. Google'ın ücretsiz
model adları değişirse `FirstModel.FREE_FIRST` güncellenir; ad bulunmazsa listedeki "flash" modeller denenir.
