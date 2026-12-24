# ADR-0087 · Vadeli strateji değerlendirmesi

## Kapsam

Yeni raporlar yalnızca geçmişin açık olan ilk %70’ini kullanır. Son %30 sınava ayrılır. Yeni stratejilerde rapor sınavla birlikte saklanır. Önceki stratejilerin geçmiş sonuçları korunur.

## Risk senaryoları

Net R sonuçları İstanbul saatine göre kapanış günü bazında toplanır. En az on aktif gün varsa sabit tohumla 500 yol üretilir. Her yol tarihsel örnekle aynı sayıda aktif gün içerir. Üç ardışık aktif günlük bloklar iadeli çekilir. Dizi sonundan başına dönülebilir.

Rapor eksi biten yolların payını, en büyük düşüşlerin ve ardışık kayıp günlerinin 95. yüzdeliğini gösterir. Gün içi düşüşler ve hiç görülmemiş fiyat şokları bu örneklemde yoktur. Bu değerler gelecekte zarar etme olasılığı veya zarar sınırı olarak yorumlanamaz.

## İleri test

Ön deneme tarih aralığı beş eşit parçaya ayrılır. İlk iki parça başlangıç eğitimidir. Her adımda sabit ve uyarlanabilir çıkışların yalnızca o ana kadar kapanmış işlemlerinin ortalama net R değeri karşılaştırılır. Eşitlikte sabit seçilir. Her iki adayda en az on işlem yoksa o adım atlanır. Seçilen adayın sonraki parçada açılıp kapanan işlemleri raporlanır. Eğitim aralığı her adımda genişler. Ekrandaki toplam bu seçim yöntemine aittir. Kayıtlı stratejinin planı değişmez.

## Korelasyon ve puan

Her coin çifti için aynı zaman aralığına ait kapanış getirilerinin Pearson korelasyonu hesaplanır. Boşluk üzerinden getiri türetilmez. En az 30 eşleşme ve iki seride de değişim gerekir. Ekranda mutlak değeri en yüksek çift görünür. Bu ölçüm pozisyon yönü veya portföy büyüklüğünü içermez.

En az 35 işlem, hesaplanabilir standart hata ve risk senaryoları varsa dört bileşene en çok 25’er puan verilir.

- İşlem başına ortalama net R, sıfır ile bir arasına kırpılır.
- Pozitif toplam R, mutlak toplam R ve senaryo düşüşünün 95. yüzdeliği toplamına bölünür. Toplam R sıfır veya negatifse bileşen sıfırdır.
- Üç ön deneme döneminin pozitif olanlarının oranı alınır.
- En iyi giriş günü çıkarılınca ortalama pozitif kalıyorsa ekside bitmeyen senaryoların payı kullanılır.

Bu puan karşılaştırma içindir. Emir yetkisine, risk bütçesine ve strateji terfisine etkisi yoktur.

## İşlem sonrası inceleme

Yalnızca mutabakatı tamamlanmış işlemler değerlendirilir. Öneri kimliği, hesap bağlamı, sembol ve yön uyuşuyorsa model ilk seviyeleri ve giriş fiyatındaki yönlü farkı görür. Pozitif fark planlanandan kötü girişi ifade eder. Model plan, gerçekleşme ve yönetim kararlarını ayrı değerlendirir. Bir seviye farkı tek başına kaybın nedenini göstermez.
