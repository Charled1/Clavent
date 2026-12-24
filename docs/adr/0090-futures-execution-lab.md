# ADR-0090 · Vadeli işlem simülasyonunda maliyet ve dolum

20 Aralık 2026 · ADR-0080 ve ADR-0088 ile birlikte uygulanır.

## Geçmiş işlemlerin yeniden fiyatlanması

Yalnız çalışma bölümünde kapanan aynı sinyaller kullanılır. Sınav verisi, strateji kabul ölçütleri
ve gerçek emir miktarı değişmez. Yeni raporlar kaydedilen stratejinin tanı verilerine eklenir.
Eski sonuçlar yeniden hesaplanmaz.

Her deneme 1.000 USDT nominal tutar varsayar. Bir önceki mumun hacmi ile kapanış fiyatının
çarpımının binde biri erişilebilir kabul edilir. Dolmayan tutar sıfır getiriyle kalır.
Deneme başına R, yalnız dolan miktarın net sonucunu planlanan toplam riske böler.
Kısmi dolum yeni sinyal üretmez. Bu model emir sırasını veya mum içindeki fiyat yolunu bilmez.

- LIQUIDITY senaryosunda önceki mumun oransal aralığı en fazla 0,25 alınır. Yarım makas 0,5 baz puan
  artı aralığın %1’idir. Fiyat etkisi, aralığın %5’i ile kullanılan derinlik payının karekökünün çarpımıdır.
  Gecikme maliyeti aralığın %2’sidir. İki yönde de olumsuz fonlama varsayılır. Sekiz saatte 1 baz puana
  aralığın binde biri eklenir. Komisyon ayarlardaki gidiş dönüş oranıdır.
- OUTAGE senaryosunda aynı giriş anındaki tüm coinler birlikte etkilenir. Zaman damgasına bağlı
  tekrarlanabilir örnekleme ile girişlerin yaklaşık %10’u kaçırılır. Gecikme maliyeti aralığın %20’sidir.
- CRASH senaryosunda likidite onda bire iner, makas dört katına çıkar. Çıkışta ters yönde en az %5
  boşluk, stop veya asıl çıkıştan en olumsuzu kullanılır. Komisyon 1,5 kat, fonlama sekiz saatte 5 baz puandır.
  Sonuçlar bu varsayımlara duyarlılığı gösterir. Senaryoların gerçekleşme olasılığı tahmin edilmez.

## Anlık ölçüm ve eşleşme

futures_lab aracı book_symbol ve isteğe bağlı book_usdt ile iki yönde en fazla 100 kademeyi okur.
Orta fiyattan aynı miktar için ağırlıklı fiyat, dolum payı, makas ve en iyi fiyata göre kaymayı hesaplar.
Derinlik bitince kalan miktara fiyat uydurulmaz. Son fonlama bilgisi yoksa boş bırakılır.
Bu anlık veriler geçmişe aktarılmaz. Araç emir göndermez.

Yeni strateji önerileri kaynak sinyalin kimliğini taşır. execution_gap aynı hesapta iki tarafı kapanmış,
sembolü ve yönü aynı işlemleri sinyal başına bir kez karşılaştırır. Fark borsa sonucu eksi canlı sanal sonuçtur.
Eski öneriler isim benzerliğiyle eşleştirilmez. Demo ve gerçek hesaplar ayrı tutulur.

## Açık pozisyon ve muhasebe

Yeni strateji emirlerinde max_bars × mum süresi, dolumdan sonra başlar. Sabit stop ve hedef korunur.
Süre dolduğunda izleyici mevcut pozisyonu kontrol edip çıkış dener. Bağlantı kesilirse tam o anda
kapanma garantisi yoktur. Acil durdurma süre planını da kaldırır. Geçmiş emirler değiştirilmez.

Borsa eşitlemesinde USDT komisyonu ve fonlama işaretleri korunur. Sadece gerçekleşmiş brüt kâr/zarar
kapanış fiyatı hesabına katılır. Fonlama tek başına kapanışı kanıtlamaz.
Giriş zamanı için varsa geçerli borsa güncelleme zamanı kullanılır. Çok parçalı dolumlarda daha önceki
komisyonlar veya gecikmeli kayıtlar eksik kalabilir. Uygulamanın doğrudan yaptığı kapanışta son dolum
komisyonu ayarlanan orandan tahmin edilir. Eşitlenmiş giriş komisyonu tekrar düşülmez.
USDT dışındaki komisyon varlıkları için kur dönüşümü yapılmaz.
