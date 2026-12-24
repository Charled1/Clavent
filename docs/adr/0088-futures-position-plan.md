# ADR-0088 · Pozisyon planı ve onaysız yönetim

20 Aralık 2026 · ADR-0024, ADR-0043 ve ADR-0085 içindeki pozisyon yönetimi kararını günceller.

## Karar

Her yeni öneri bir plan taşır: iki ara hedef, her birinde satılacak pay, stopun fiyatı ne kadar geriden izleyeceği, kaç ters kapanışta çıkılacağı ve en uzun süre. Sayıları ajan o kurulum için seçer; planı olmayan öneri reddedilir. Elde tutma maliyetini ajan yazmaz, uygulama son fonlama oranlarından ölçer. Oran okunamazsa sekiz saatte %0,01 sayılır.

Pozisyon açılınca planı uygulama yürütür ve onay istemez (kullanıcı kararı: "onay kartı çıkmasın ya agent demek otonomluk demek").

| Kim karar verir | Otomatik yönetim açık | Kapalı |
|---|---|---|
| Planın adımları | Onaysız | Onaysız. Plan, onaylanan kartta özetlenir ve parmak izinin bağlandığı anahtara dâhildir |
| Ajanın plan dışı adımı (`futures_stop_propose`, `futures_action_propose`) | Hemen yapılır, sonucu araç cevabında döner | Kart ve cihaz onayı |
| Kullanıcının kendi açtığı, uygulamanın devraldığı pozisyon | Kart ve cihaz onayı | Kart ve cihaz onayı |

Otomatik yönetim, ADR-0085'teki otomatik giriş anahtarıdır. Cihaz doğrulamasıyla açılır, borsa ortamı ve API anahtarına bağlıdır, ajan değiştiremez. Taramanın kapalı ya da duraklatılmış olması yalnız yeni girişleri durdurur.

Stratejilerin pozisyonları (ADR-0080) sınandıkları sabit çıkışlarla kalır, planları yoktur. Deneyler de sabit çıkışlıdır.

## Adımlar

| Adım | Ne zaman | Ne yapılır |
|---|---|---|
| BREAKEVEN | İlk ara hedefe ulaşılınca | Stop, iki komisyonu, kaymayı ve süre sonuna kadarki elde tutma maliyetini karşılayan fiyata çekilir. Bu stop yerine oturmadan satış yapılmaz |
| TP1, TP2 | Ara hedefte | Kalanın seçilen payı, yalnız azaltan piyasa emriyle satılır |
| TRAIL | İlk satıştan sonra | Stop, fiyatı saatlik ATR'nin seçilen katı geriden izler. En az çeyrek ATR ilerleyince değişir |
| INVALIDATION | Kapanan saatlik mum ve anlık fiyat tez seviyesinin ötesindeyse | Kalan kapatılır |
| MOMENTUM | Masraflar karşılanmışken art arda seçilen sayıda saatlik kapanış ters giderse | Kalan kapatılır |
| TIME | Süre dolunca | Kalan kapatılır |
| GUARD | Borsada stop yoksa | Son seviyesine yeniden konur. Fiyat o seviyeyi geçtiyse kalan kapatılır |

Hiçbir adım başlangıç riskini artıramaz: stop yalnız sıkılaşır, büyüklük yalnız azalır. Sanal pozisyonlar aynı kararları aynı kodla alır.

## Emirlerin güvenliği

- Stop ve son hedef borsada durur. Ara hedefleri, izleyen stopu ve çıkışları uygulama yürütür.
- Stop değişirken önce yenisi konur, sonra eskisi kalkar. Binance aynı yönde tüm pozisyonu kapatan ikinci emri -4130 ile reddederse, aynı büyüklükte yalnız azaltan bir emir yeni seviyeyi tutar, eskisi kalkar, kalıcı emir konur ve ara emir silinir. Bu davranış resmî belgede yazmıyor; açık kaynak projelerin hata kayıtlarından alındı ve gerçek borsada denenmedi.
- Her adımdan önce hesap yeniden okunur ve karar borsadaki duruma göre tekrarlanır. Cevabı kaybolan satış emir kimliğiyle sorulur, körlemesine tekrarlanmaz.
- Reddedilen adım on dakika sonra, reddedilen çıkış bir sonraki bakışta yeniden denenir. Pozisyon kartı son adımın yapılamadığını söyler.
- Kullanıcı pozisyonu borsada büyütürse plan ona dokunmaz. Elle kısmi kapatma eşitlenir, plan kalanla sürer.
- Acil durdurma bütün planları bitirir ve otomatik yönetimi kapatır. Borsadaki stop ve hedef kalır.
- Adımlar bildirim ya da balon göndermez; günlüğe ve denetim kaydına yazılır. Yalnız stop yerine konamazsa kullanıcı uyarılır.

## Bakış aralığı

Telefon uyanıkken dakikada bir, uyurken alarmla yaklaşık beş dakikada bir bakılır. Derin uykuda Android bu alarmı dokuz dakikaya kadar erteleyebilir. Arada değip dönen bir ara hedef kaçırılabilir. Adım gerekmeyen bakış tek mum isteğidir; hesap on dakikada bir ya da bir adım gerektiğinde okunur.

Alarm, beklemede uyuyan döngüyü de uyandırır. Önceki sürümde derin uykuda bekleme süresi ilerlemediği için bekleyen limit emrinin kontrolü durabiliyordu.

## Bilinen sınırlar

- Strateji pozisyonlarının laboratuvardaki süre sınırı gerçek hesapta uygulanmaz.
- Gerçek K/Z, fonlama gelir ve giderini ve giriş komisyonunu içermez. Sanal pozisyonun elde tutma maliyeti tahminidir.
- Gölge işlemler (geçilen öneriler) planı izlemez, ilk stop ve hedefle değerlendirilir.
