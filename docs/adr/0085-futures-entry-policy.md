# ADR-0085 · Vadeli giriş onayı ve emir süresi

20 Aralık 2026 · ADR-0024, ADR-0079 ve ADR-0080 içindeki giriş onayı kararını günceller.

## Yetki

Varsayılan olarak her öneri cihaz onayı bekler. Kullanıcı Ayarlar → Vadeli içinde cihaz doğrulamasıyla otomatik girişi açabilir. Yetki seçili borsa ortamı ve API anahtarına bağlıdır. Aktif anahtar ya da ortam değişince ve acil durdurmada kapanır. Ajan bu tercihi değiştiremez. Ajanın mevcut sınırlar içinde işlem kurallarını değiştirme yetkisi devam eder.

Tarama açık ve duraklatılmamışken iki kaynaktan gelen yeni öneriler uygun olabilir.

- Etkin taramanın ayırdığı analiz kimliği, sembol ve yön bir kez eşleşir. Uygulama yeniden başlarsa bellekteki eşleşme kaybolur.
- Canlı denemeyi geçen bir stratejinin yeni sinyali normal emir kontrollerinden geçer.

Sohbet önerileri ve eski kartlar bu yetkinin dışındadır. Uygulamanın açtığı pozisyonların yönetimi aynı tercihe bağlıdır (ADR-0088). Emir gönderimi aynı hesap kilidi, güncel fiyat, büyüklük sınırı ve risk denetimlerini kullanır. Otomatik girişi kapatmak gönderilmiş emirleri iptal etmez. Bekleyen emir dolmuş sayılmaz.

## Süre ve çıkışlar

Ajan her yeni öneride giriş fiyatı, stop, hedef ve bekleme süresini dakika cinsinden verir. Binance [GTD son tarihi](https://developers.binance.com/docs/derivatives/usds-margined-futures/trade/rest-api/New-Order) için 600 saniyeden fazlasını ister. Tam dakika ile en küçük değer 11 olur. Kartın onay süresi, gönderilmiş emrin bekleme süresi ve stratejinin sanal pozisyon süresi ayrıdır.

Strateji kaydında stop ATR katsayısı, hedef R katsayısı ve bekleme süresi gerekir. SET_WAIT aktif stratejinin gelecekteki emirlerini değiştirir. Önceki sürümde kaydedilmiş strateji ve öneriler süre belirtilmediğinde eski 240 dakikayı korur. Sanal limitler uzun aralarda dakika verisini sayfa sayfa işler.

## Laboratuvar

Karşılaştırma aynı sembol ve yön dağılımını kullanır. Aynı anda kapanan işlemlerin net sonucu düşüş ve eğri hesabına birlikte girer. Açılış hedefi geçtiyse hedef fiyatı kullanılır. Mum içindeki sıralama bilinmiyorsa stop önceliklidir. Strateji sınavı sonraki mumun açılışından giriş varsayar. Gerçek emirlerin dolma olasılığını ölçmez.
