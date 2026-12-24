# ADR-0024: Vadeli emir kapısı ve onay yolu

Tarih: 2026-11-26 · Durum: kabul edildi · ADR-0002, ADR-0009 ve ADR-0023'ü tamamlar.

## Bağlam
Kullanıcı Binance USDⓈ-M üzerinde teknik analizle öneri almak istiyor; her gerçek emri kendi telefonunda onaylayacak.
Ajanın yetkili olduğu kabuk uygulama verisine yazamaz, ancak öneri/aracı içerikleri prompt injection taşıyabilir.
Bu nedenle emir hakkı, kural değiştirme hakkı ve öğrenme davranışı birbirinden ayrılmalıdır.

## Karar
1. **Emanet/gözetimsiz emir modu yoktur.** Gerçek emrin tek yolu `OrderExecutor`; yalnız `ConfirmedTap` alır.
   `ConfirmedTap` özel kurucusu kapalıdır ve `fromBiometric` yalnız `ui/futures/ConfirmGate.kt` içinden çağrılır.
   Bildirim yalnız uygulamayı kartla açar; görev, sohbet, tam onay ve otomatik onay emir göndermez.
2. **Saf emir kapısı:** `OrderGate`, R1–R9 ve H1–H7 kurallarını onay anında güncel piyasa/hesap verisiyle çalıştırır.
   BLOCK halinde Onayla düğmesi yoktur. `RuleSet` varsayılanları kullanıcı ayarlarıdır; ajan değiştiremez.
3. **H3 boyutlandırma:** notional = `min(risk bütçesi ÷ stop oranı, equity × leverage × %60)`. Miktar sembol adımına
   `BigDecimal` ile aşağı yuvarlanır. H3 kontrolü savunma amacıyla korunur. R6 aşımı kontrolü de kalır; normal
   boyutlandırma zaten bütçeyi aşmaz.
4. **Sanal mod:** PAPER sayı/hesap kuralları R5, R8a, H1, H2, H4 ve H6'yı atlar; diğer kurallar geçerlidir.
   `countOnly` yalnız bu kural kümesinin BLOCK'larından oluşursa taramanın sanal pozisyon açmasını sağlar.
   4h trend eksikliği/uyumsuzluğu R1 olarak raporlanır.
5. **Korumalı ekran:** Vadeli kartı, kural kartı ve Ayarlar → Vadeli açıkken `ProtectedScreen` sayacı > 0 olur.
   Onay/gevşetme/gerçek uç geçişi, gerçek pozisyon kapatma, kâr al ve emir iptali framework `BiometricPrompt` ile
   cihaz kimlik doğrulaması ister; ajan bunu geçemez. Değişiklik 2026-12-06 (kullanıcı kararı, Orion t10): sayaç
   artık ajanın ekran kontrolünü kapatmaz, yalnız `device_status`'ta `protected_screen` olarak görünür. Ajan Vadeli
   ekranında okur, kaydırır, dokunur ve geri döner; gerçek işlem yine parmak izinde durur. Önceki kilit dokunma ve
   kaydırmayla birlikte geri tuşunu da kapatıyordu ve ajan ekrandan çıkamıyordu.
6. **Anahtar politikası:** varsayılan uç testnet'tir. Anahtar/secret yalnız `SecretStore` içinde; hiçbir loga veya
   modele sızmaz. Gerçek uçta para çekme izni açık anahtar ve vadeli izni kapalı anahtar reddedilir.
7. **Öğrenilen kurallar yalnız kısıtlar:** L kuralları WARN olarak başlar, kanıtla BLOCK olabilir; hiçbir kural
   kapıyı GO'ya çeviremez. Terfi eşiği: en az 10 gerçek+sanal isabet ve ortalama R < 0. Deneyler yalnız sayısal
   R eşiklerinden birini değiştirir; başarı ölçütü ≥30 pozisyon, daha yüksek ortalama R ve daha kötü olmayan
   maksimum düşüş. Kart yalnız sıkılaştırmayı uygular; gevşetme Ayarlar'da doğrulama ister. BLOCK öğrenilen kuralın
   silinmesi de gevşetmedir: etkin hesap bağlamında biyometrik doğrulama, kural geçmişi ve günlük kaydı zorunludur.
8. **Sanal analiz sınırı:** günlük varsayılan 24 model analizi; yalnız kullanıcı değiştirir. Tarama, doğrudan sanal
   açılış ve sanal sonuç aynı bağlam/gün rezervasyon sayacını paylaşır. Rezervasyon atomik olarak ya sanal pozisyonla
   değiştirilir ya da tamamlanan tarama olarak kalır; başarısız analiz de kotayı tüketir. Sanal sonuçlar gerçek
   PnL/istatistiğine karışmaz.
9. **Gün başı risk baseline'ı:** H4 yalnız İstanbul gece yarısında yakalanan özkaynak baseline'ıyla hesaplanır.
   Eksik baseline gerçek girişleri bloklar. Kullanıcı, kaçırılan baseline'ı Ayarlar → Vadeli içinde mevcut özkaynağı
   cihaz doğrulamasıyla açıkça onaylayarak kurabilir; otomatik senkronizasyon asla sonradan baseline uydurmaz.
10. **Pozisyon koruması:** giriş dolunca stop ve TP hemen borsaya konur. Stop konamazsa pozisyon piyasa emriyle
   kapatılır ve bildirilir. Acil durdur bekleyen giriş emirlerini iptal eder, stop/TP'ye dokunmaz ve taramayı
   kapatma isteğini yayınlar.

## Biyometrik uyumluluğu
Compile SDK 36 yalnız `BiometricPrompt.Builder` public API'sini gösterir. API 36'da Builder doğrudan, API 29–35'te
aynı Builder reflection ile kullanılır; her iki yolda `CancellationSignal` kullanılır. API 29'da
`setDeviceCredentialAllowed`, API 30+ üzerinde `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` seçilir.

## Sonuçlar
- Ajanın gerçek emir gönderme yolu yoktur; emir kapısı uygulama kodunda, ajan çalışma alanının dışındadır.
- Kural öğrenme kapıyı gevşetemez; kullanıcı onayı olmadan gerçek para riski oluşmaz.
- Testnet varsayılanı ve cihaz doğrulaması yanlış uç/yanlış kişi riskini azaltır; gerçek hesap entegrasyonu
  ayrıca cihazda doğrulanmalıdır.

## Ek (2026-11-30): sembol kaldıracı ve marjin türü emirden önce ayarlanır

Binance kaldıraç ve marjin türünü sembol başına tutar; tarama her seferinde başka sembol önerdiği için "borsa kaldıracı ayardan farklı" engeli neredeyse her gerçek öneride çıkıyordu. Gerçek giriş emrinde, parmak izi onayından sonra ve gate yeniden kontrolünden önce, sembolün kaldıracı (`POST /fapi/v1/leverage`) ve marjin türü (`POST /fapi/v1/marginType`) uygulama ayarına çekilir, sonra yeniden okunup doğrulanır. Borsa kabul etmezse ya da okunan değer tutmazsa emir engellenir (Türkçe sebep). Kapatma ve risk azaltan işlemler ayar değiştirmez. Kullanıcı onayı: 2026-11-30.

## Ek (2026-11-30): onaydan sonraki fiyat payı

Onaydan sonra hesaplanan miktar ve notional'ın onaylananla birebir (1e-8) aynı olması isteniyordu; fiyatın en küçük
kıpırtısı emri engelliyordu. Yeni kural: anlık fiyat, karttaki girişten en fazla |stop − giriş| × %25 uzaklaşabilir
(`PriceBand`). Gönderilen miktar onaylanan ile yeni hesaplananın küçüğüdür; onaylanandan fazlası gitmez. Küçülen
miktar H5'e yeniden bakılarak denetlenir. Bütün kapı kuralları (R6, R8b, H4 …) yeni fiyatla yine çalışır. Biyometrik
bağ; sembol, yön, giriş, stop, TP ve üst sınır miktarı kapsar; pencerede pay yazar. Bant emir öncesi kontroldür,
piyasa emrinin dolum kaymasını sınırlamaz. Kullanıcı onayı: 2026-11-30 (önerilen %15 yerine %25).

## Ek (2026-11-30): giriş limit emirdir

Market giriş, onay anındaki fiyatla yeniden hesaplanan R/R yüzünden kartta geçerli görünen önerileri engelliyordu. Yeni
kural: giriş, kurulumun yazdığı fiyattan (tick'e yuvarlanır) **LIMIT + GTD, 4 saat** olarak gider; kapı ve miktar limit
fiyatla hesaplanır. Bir önceki ekteki fiyat payı (`PriceBand`) kalkar. Fiyat stopu ya da hedefi geçtiyse emir gitmez
(`price_passed`). Onaylanan öneri `PENDING` olur, gönderilmeden önce kaydedilir; bekleyen emir pozisyon ve günlük işlem
hakkı tutar, dolmadan biterse hak geri gelir. Uygulama bekleyen emre 3 saniyede bir bakar (kısmi wake lock, 60 sn'lik
yedek alarm). Dolunca stop ve TP konur; kısmi dolumda kalan iptal edilir. Stop kesin reddedilirse pozisyon kapatılır;
yanıt kaybolursa borsadaki emirlere bakılıp eksik olan yeniden konur. Fiyat girişten önce hedefe varırsa emir iptal
edilir. Kullanıcı bekleyen emri kartından iptal edebilir (risk azaltır, onay istemez). Sanal işlemler de limitten açılır.

**Kabul edilen risk:** stop, dolumdan sonra konur; telefon kapalı, internetsiz ya da uygulama durdurulmuşken dolan emir,
uygulama geri gelene kadar stopsuzdur. Bekleyen emir varken test/gerçek hesap değiştirilirse diğer hesabın emri, o hesaba
dönülene kadar izlenmez. Kullanıcı kararı: 2026-11-30 (testnet denemesi yapılmadan, 4 saat bekleme).

## Ek (2026-12-01): sanal portföy ve her kurulumun sanalda açılması

`futures_propose` ile gelen, seviyeleri geçerli her kurulum, gerçek kapı engellese de uygulama tarafından sanalda limit olarak
açılır (aynı coin ve yönde bir tane). Sanal portföyün limiti ayarlardadır (varsayılan 1000 USDT); her işlem limitin %10'u
marj kullanır. Boş marj %10'un altındaysa yenisi açılmaz; kullanıcı portföyü sıfırlar (geçmiş ve dersler kalır, açıklar yeni
bakiyeye sayılmaz). Bu işlemler analiz kotası harcamaz. Kalite kuralına takılanlar `ruleBlocked` işaretlenir ve deney
karşılaştırmasının normal grubuna girmez; gerçekle birlikte açılan aynı öneri kanıtta bir kez sayılır. Gerçek emir yolu
değişmez. Kullanıcı kararı: 2026-12-01.

## Ek (2026-12-01): sanal giriş beklemez

Sanal ve deney işlemleri limit fiyatından hemen dolmuş sayılır; bekleyenler de ilk turda açılır. Fiyat stopu ya da hedefi
zaten geçtiyse açılmaz. **Kabul edilen sapma:** fiyat girişe hiç gelmese de işlem sayılır, bu yüzden sanal sonuç gerçek limit
emirden iyi görünebilir (hedefe doğru uzaklaşan fiyat kazanç yazar). Gölge işlemler ve gerçek emir beklemeye devam eder.
Kullanıcı kararı: 2026-12-01.
Yeniden onay (2026-12-05): Orion cihaz raporu (C1b) değmeyen girişin kazanç yazdığını bildirdi; kullanıcı davranışı aynen
korudu. Hemen dolan sanal işlem `futures_paper_cancel` ile iptal edilemez (`NOT_CANCELLABLE`); iptal yalnız bekleyen
gölgede çalışır. Bu bir hata değildir, yeniden açılmaz.

## Ek (2026-12-05): sanal katmanda R kuralları uyarır

Sanal işlemde (`GateMode.PAPER`, `futures_paper_open`) yerleşik R kuralları (R1 … R8b) engellemez; uyarıya döner,
metni `paper, not blocking:` ile başlar. Girdi/seviye/borsa adımı, hesap, H kuralları ve öğrenilmiş kurallar engellemeye
devam eder. Gerçek emir (`GateMode.REAL`) hiç değişmez. **Neden:** R7a + R7b + R4 birlikte bazı kurulumları (ör. dolmayacak
retest limiti) sanalda bile imkânsız kılıyordu; para riski yok. **Bedel:** sanal sonuçlar gerçek kurallardan sapabilir;
dersler bunu uyarı satırından görür. Kullanıcı kararı: 2026-12-05 (Orion raporu C1).

## Ek (2026-12-05): sanal giriş yalnız gerçek dokunuşla dolar

2026-12-01'de sanal işlemler limit fiyattan anında dolmuş sayılmıştı. Kullanıcı 2026-12-05'te bunun neredeyse kesin kâr
ürettiğini ve dersleri sahteleştirdiğini bildirdi; canlı fiyatla beklemek de dokunuşu kaçırıyordu (iki bakış arasında
değip dönen fiyat). Yeni kural: sanal (PAPER, EXPERIMENT, SHADOW) giriş yine 4 saatlik limit beklemesidir ve emir
verildiğinden beri Binance **1 dakikalık mumlarına** bakılır: alışta mumun en düşüğü, satışta en yükseği girişe değdiyse
o dakikada limit fiyattan dolar. Emrin verildiği dakika yalnız kapanışıyla sayılır (o mumun uç değerleri emirden eski
olabilir). Değmeden önce hedefe giderse ya da süre dolarsa düşer, ders üretmez. Aynı dakikada hem değip hem hedefe varan
işlem dolmuş sayılır; çıkışı saatlik mumda temkinli kuralla (`advance`) değerlendirilir. Mum alınamazsa (ağ) bekler.
"Limite yakınsa dolmuş say" payı reddedildi: dakika mumu dokunuşu kesin gösterir, uydurma pay gerekmez.
