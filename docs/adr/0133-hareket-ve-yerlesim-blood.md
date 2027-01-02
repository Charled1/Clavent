# ADR-0133: Hareketin ve çizimin hesabı Blood'da

Tarih: 2027-01-02 · Durum: kabul edildi. ADR-0130'u tamamlar.

## Bağlam
Mum grafiği taşındıktan sonra otuzdan çok ekran hâlâ değeri yere Kotlin'de çeviriyordu. Düşünme bulutu, uygulama evreni,
açılıştaki uyanış ve dokunuş işareti de kendi formüllerini taşıyordu (#50).

## Karar
- Değeri ekrandaki yere çeviren her çizim `ChartGeometry.axis` kullanır; hesap `grafik/eksen`dedir.
- Bulut, evren, halka, toz, dokunuş işareti, ip ve tek sayılık eğriler `grafik/hareket.blood` içindedir. Kotlin `Motion`
  ile sorar ve çıkan sayıyı boyar.
- Android'in tuvali, yazı ölçüsü, renk, dokunma ve erişilebilirlik Kotlin'de kalır. Sabit işaretler, bölücüler ve Compose'un
  açılma ile solma geçişleri hesap yapmadığı için taşınmaz.
- `scripts/graphics-inventory.py` her dosyanın durumunu yazar. Yeni bir dosya "İncelenecek" olarak başlar.

## Sonuçlar
- Kitaplık yüklenemezse `axis` aynı hesabı Kotlin'de yapar. Eğriler son yerinde durur; bulut, evren ve ip çizilmez.
- Eski Kotlin formülleriyle Blood'un bulut ve evren sonuçları taşımadan önce karşılaştırıldı; ikisi uyuştu.
- Strateji kurallarının SMA, sapma ve ADX hesabı grafik değildir; Kotlin'de kalır.
