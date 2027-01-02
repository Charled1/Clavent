# ADR-0130: Mum grafiği ve göstergeler Blood'da

Tarih: 2027-01-01 · Durum: kabul edildi. ADR-0025'in yerine geçer.

## Bağlam
2.0'da grafikler de Blood'a taşınıyor (#50). Vadeli grafiği bir WebView içinde TradingView kitaplığını çalıştırıyordu;
RSI ve MACD Kotlin'deydi. Grafik açmak ayrı bir tarayıcı süreci istiyordu ve ekran okuyucu mumları göremiyordu.

## Karar
- `native/beyin/grafik` eksenleri, EMA, RSI, MACD ve ATR'yi, mumların yerini, çizimleri, imleci ve kaydırma ile
  yakınlaştırmayı hesaplar. Çıktı düz bir çizim listesidir.
- `CandleChart` bu listeyi Compose tuvaline boyar; sayıyı ve saati telefonun diliyle yazar, seçili mumu ekran okuyucuya
  söyler. Android'in tuvali Kotlin'de kalır.
- `Indicators` Blood'u çağırır. Emir kapısı aynı sayıları okuduğu için `IndicatorsBloodTest` sonucu Kotlin kurallarıyla
  bit bit karşılaştırır. Kitaplık yoksa ya da fiyat sayı değilse `IndicatorRules` kullanılır.
- Lightweight Charts, WebView sayfası ve derlemedeki indirme kaldırıldı.

## Sonuçlar
- Grafik seksen mumla açılır; iki parmakla hepsi görünür. Dokununca o mumun değerleri okunur.
- MACD farkı çizgi yerine sütun olarak görünür.
- Blood kitaplığı yüklenemezse mum grafiği çizilmez; emir kuralları çalışmayı sürdürür.
