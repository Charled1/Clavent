# ADR-0036: Yatırım fiyat kaynakları

**Durum:** Kabul · **Tarih:** 2026-11-26 · ADR-0018'in tablet portföy bağlantısının (tailnet cleartext istisnası) yerini alır.
Spec: `docs/superpowers/specs/2026-11-26-investment-core-design.md`.

## Bağlam
Portföy önceden kullanıcının tablet uygulamasından tailnet üzerinden düz HTTP ile çekiliyordu. Yatırım çekirdeği
portföyü telefonda tutar (`budget.db` v2: asset, trade, deposit, price, target, invest_note). Fiyatlar artık telefondan
gelmeli: altın, emtia, BIST, kripto ve TEFAS fonları. Kullanıcı anahtar, hesap veya ücretli API istemiyor.

## Karar
- **Yahoo Finance chart** (`query1.finance.yahoo.com/v8/finance/chart/<ticker>`): BIST (`<SEMBOL>.IS`), ons altın
  (`GC=F`), gümüş (`SI=F`) ve USD/TRY (`USDTRY=X`). `meta.regularMarketPrice/currency/regularMarketTime` okunur.
- **Binance public ticker** (`api.binance.com/api/v3/ticker/price?symbols=[...]`): kripto, tek çağrıda, `<SEMBOL>USDT`.
- **TEFAS** (`POST www.tefas.gov.tr/api/funds/fonFiyatBilgiGetir`, gövde `{"fonKodu","dil":"TR","periyod":1}`): fon
  fiyatı, en yeni satır. Plan aşamasında düşünülen `BindHistoryInfo` ucu emekliye ayrılmış (404 ERR-006), yeni uç canlı
  doğrulandı.
- Üçü de anahtarsız ve resmî olmayan uçlardır; yalnız okuma yapılır, HTTPS dışında trafik yoktur.
- Sıklık (`PriceSchedule`): kripto 15 dk; BIST/altın/emtia piyasa açıkken saatlik, kapalıyken günde bir; fon 18:30'dan
  sonra günde bir; mevduat hiç (faiz formülle). Fiyat satırının zamanı çekme zamanıdır.
- Gram ve çeyrek altın ons fiyatı × USD/TRY'den hesaplanır (gram = ons / 31,1035; çeyrek = gram × 1,75).

## Yedek
- Bir kaynak düşerse yalnız o kaynağın varlıkları "fiyat eski" görünür; diğerleri etkilenmez.
- 10:00 ve 20:00 notunda eski fiyat varsa ajan bir toplu görevle `web_search`/`web_fetch` kullanıp
  `portfolio_record_price` çağırabilir. Web içeriği `<untrusted>` sayılır; ajan kaynaklı fiyat (`AGENT_WEB`) son
  fiyattan %20'den fazla saparsa reddedilir. Ekranda "fiyatı asistan webde buldu" diye işaretlenir.

## Sonuçlar
- Uçlar haber vermeden değişebilir (TEFAS'ta oldu); okuyucular küçük ve kaydedilmiş yanıtlarla test edilir, bozulan
  uç tek dosyada düzelir.
- USDT ≈ USD kabul edilir; kripto TL değeri USD/TRY ile hesaplanır, kur yoksa varlık toplamdan çıkar ve "eski" görünür.
- Ons'tan hesaplanan gram altın Kapalıçarşı ve banka fiyatından farklı olabilir; ekranda "ons'tan hesaplanan" yazar.
- Tablet bağlantısı, `PortfolioFile`/`PortfolioClient`, portföy adresi ayarı ve tailnet cleartext istisnası
  kaldırıldı; ağ yapılandırması tamamen HTTPS.
- Loglara yalnız kaynak adı yazılır; fiyat, tutar ve sembol yazılmaz.

## Reddedilenler
- **Her şey Yahoo:** TEFAS fonları Yahoo'da yok; kripto için Binance daha taze ve tek çağrılık.
- **Her şey ajan (web):** her güncelleme model çağrısı, yavaş ve pahalı; doğrulanamayan sayı riskini her fiyata yayar.
- **Ücretli veya anahtarlı API:** kullanıcı istemiyor; anahtar saklama yüzeyi açar.
- **Tablet bağlantısında kalmak:** tablet açık olmalı, düz HTTP istisnası gerekir, ajan portföyü yazamaz.
