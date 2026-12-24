# ADR-0086 · Vadeli risk bütçesi ve strateji sınaması

20 Aralık 2026

## Emir kontrolü

Gerçek emir için günlük zarar bütçesi gün başı özkaynağı ile H4 yüzdesinin çarpımıdır. Gün başından bu yana özkaynak azaldıysa bu farkı bütçeden düşeriz. Gün içindeki kazanç başlangıç bütçesini artırmaz.

R6 yüzdesini iki katsayıdan küçük olanıyla çarparız.

- Kalan günlük bütçenin ilk bütçeye oranı
- 1 / (1 + ardışık kayıp sayısı)

Planlanan stop riski ayrıca kalan günlük bütçeyle sınırlıdır. Miktar adımı aşağı yuvarlanır. Diğer sınırlar daha küçük miktar gerektiriyorsa onlar geçerlidir. Komisyon, kayma ve fiyat boşluğu nedeniyle gerçekleşen kayıp değişebilir. Emir öncesindeki ikinci hesaplama onaylanan miktarı aşamaz.

H4 zaten emri reddetmişse kurulumun kendi koşullarını sanal kayıt için temel bütçeyle sınarız. Böylece hesap engeli varken sıfır miktar yüzünden ilave ret nedenleri üretmeyiz.

## Piyasa koşulları ve çıkışlar

Sinyal mumu kapanınca önce son gerçek aralığı önceki ATR(14) ile karşılaştırırız. En az iki katı ani hareket sayılır. Diğer mumlarda 20 mumluk net değişimin mutlak değerini, ardışık kapanış değişimlerinin mutlak değerleri toplamına böleriz. Oran en az 0,4 ve net hareket en az bir ATR ise işaret trend yönünü verir. Diğer durumlar yataydır. Geçmiş eksikse sınıflandırma bilinmiyor olarak kalır.

Ajan stratejiyi kaydederken sabit veya uyarlanabilir çıkış seçer. Varsayılan sabittir. Uyarlanabilir seçenekte yönle uyumlu trend hedef katsayısını %25 artırır ve 10R ile sınırlar. Ani hareket stop katsayısını %25 artırır ve 6 ATR ile sınırlar. Hedef yeni stop mesafesinden hesaplanır. Bu hesap yalnızca girişte yapılır. Açık pozisyonların stopu gevşetilmez.

Bu eşikler ilk deneme için seçilmiş varsayımlardır. Aynı dönemde sabit ve uyarlanabilir sonuçları işlem sayısı, gün sayısı, ortalama R ve düşüşle karşılaştırmak gerekir. Laboratuvarın sonraki mum açılışından giriş varsayımı ve gerçek limit emirlerinin dolmama ihtimali devam eder.

## Tek güne bağımlılık

İşlemler İstanbul saatine göre giriş günlerinde gruplanır. Toplam R değeri en yüksek günün tüm coinleri çıkarılır ve kalan işlemlerin ortalama R değeri hesaplanır. Bu değer pozitif değilse strateji ön denemeden ya da mühürlü sınavdan geçemez. Denemeden kanıtlanmış duruma geçiş için aynı ölçüt son 60 kapanmış sanal işlemde uygulanır. En az 20 işlem ve beş giriş günü ile mevcut hata eşiği de aranır. Eski sınavlar geriye dönük değiştirilmez.

Bu kontrol bir duyarlılık sınamasıdır. Gelecekteki getiri için güven düzeyi vermez.
