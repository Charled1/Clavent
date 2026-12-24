# ADR-0091 · Tarama sırasında piyasa verileri

20 Aralık 2026

## Veri kaynakları

Ajan, ön elemeden geçen aday için market_data çağrısına intelligence=true ve tarama kimliğini ekler.
Aynı anda etkin olan tarama ile sembol eşleşirse sonuç tarama ayrıntısına yazılır. Yeni bildirim
gönderilmez. liveMarket, demo hesapta da gerçek piyasanın herkese açık verilerini kullanır.
Hesabın kendi fiyatları ve emir kuralları değişmez.

- Binance USDT vadeli işlem mumlarında agresif alış miktarının iki katından toplam hacim çıkarılır.
  CVD(20), bu farkın kapanmış son 20 mumdaki toplamıdır. Stratejiler cvd(n) ve btc.cvd(n)
  kullanabilir. Eksik hacimler ve tamamlanmamış pencereler bilinmeyen değer üretir.
- Açık kontrat farkı tam bir saat aralıklı iki gözlemden hesaplanır. Son gözlem en fazla bir saat eskidir.
  Fonlama son ödemelerin sekiz saate göre normalleştirilmiş ortalamasıdır.
- Defter dengesi ilk on alış ve satış kademesinin fiyat × miktar tutarlarından hesaplanır.
  Fark toplama bölünür. Bir dakikadan eski defter kullanılmaz.
- Tarama açıkken Binance !forceOrder@arr akışı dinlenir. SELL long, BUY short kapanışını gösterir.
  Ortalama dolum fiyatı ile gerçekleşen miktar çarpılır. Son 15 dakikadaki örnekler ve gözlem süresi
  gösterilir. Bunlar tüm likidasyonları kapsamaz. Bağlantı kesilince pencere sıfırlanır.
  Bellekte en fazla 5.000 olay tutulur. Yeniden bağlanma aralığı 5 saniyeden 5 dakikaya çıkar.
- CoinPaprika /v1/global çağrısı BTC piyasa değeri payını ve toplam piyasa değerinin günlük değişimini
  getirir. Sabit adrese hesap anahtarı, sembol veya kullanıcı verisi gönderilmez. İstek beş dakikada
  en çok bir defa yapılır, bir saatten eski sonuç atılır.

## Laboratuvar

Her sembol ve zaman diliminin saat içindeki ilk ölçümü saklanır. Yerel arşiv en son kullanılan 100
sembol ve zaman dilimi çiftiyle, çift başına 500 saatle sınırlıdır. futures_lab aracına market_symbol ve
tf verildiğinde ölçümden sonraki ilk tam saatlik mumun açılıştan kapanışa brüt yüzde değişimi hesaplanır.
Yalnız kapanmış mumlar kullanılır. O sırada oluşmakta olan mum değerlendirilmez.

Her gösterge kendi pozitif ve negatif gruplarında ayrı sayılır. BTC payı için %50 referans alınır.
Likidasyonlarda 15 dakika izlenmiş long tutarı eksi short tutarı kullanılır. Eksikler ve sıfırlar iki
grupta da sayılmaz. Her grupta örnek sayısı ve ortalama birlikte raporlanır. Bunlar tarama ile seçilmiş
örneklerdir. Nedensellik, bağımsızlık ya da maliyet sonrası kârlılık göstermez. Veri toplamaya
başlamadan önceki gözlemler tahmin edilmez. Strateji sınavı ve emir yetkisi değişmez.
