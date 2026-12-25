# ADR-0121: Seçilebilir stiller

**Durum:** Kabul edildi (2026-12-25)

## Bağlam
Uygulamanın tek bir görünümü vardı. Kullanıcı farklı tarzlar istedi ve örnek olarak tanınmış bir markanın tasarım
çözümlemesini gösterdi. O sayfa bağımsız bir incelemedir; markanın adı, yazı tipi ve simgeleri kullanılamaz.

## Karar
- Beş stil var: Clavent, Cam, Sade, Defter, Kontrast. Adları ve değerleri kendimizindir; hiçbirinde marka adı geçmez.
- Bir stil (`LookStyle`) açık ve koyu renkleri, köşeleri, harfleri ve çizgi kalınlığını taşır. Hepsi `ui/theme/Looks.kt` içindedir.
- Cam için ayrıca zemindeki ışıklar, yarı saydam panel ve ışık alan kenar vardır (`Glass.kt`). Açılan pencereler ve menüler
  okunaklı kalsın diye dolu renktir. Başka uygulamanın üstündeki küçük sohbet, telefon izin veriyorsa arkayı bulandırır.
- Ekranlar stili bilmez; renk, köşe ve çizgiyi temadan okur. Yeni stil eklemek için ekran değişmez.
- Seçim `AppSettings.look` içinde durur, Ayarlar → Görünüm'den değişir ve hemen uygulanır. Açık/koyu seçimi ayrı kalır.
- Yazı tipleri telefonun kendi yazı tipleridir; dosya ve bağımlılık eklenmedi.

## Sonuç
Karşıtlık testleri her stili açık ve koyu temada denetler. Yerleşim, davranış ve onay kuralları değişmedi.
