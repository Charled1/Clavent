# ADR-0093 · Elenen kararların sanal sonuçları

Dersler ekranı ve futures_lessons aracı, son 30 günde önerilen ve elenen işlem fikirlerini
takip eder. Kaydedilmiş bir giriş, stop ve hedef gerekir. Ajanın hiç teklif üretmediği
ön eleme sonuçları için hayalî bir işlem oluşturulmaz.

## Takip

Zaten sanal takip varsa o sonuç kullanılır. Aksi halde fiyatları geçerli olan, engellenen,
seçilmeyen veya süresi dolan öneri için ilk bekleme süresi henüz dolmamışsa gölge emir
izlenir. Önerinin ilk zamanı ve bekleme sonu korunur. Bu takip sanal portföy teminatı
ayırmaz, emir göndermez ve açılış bildirimi üretmez. Gölge işlemler de kademeli çıkış,
takip eden stop, tez seviyesi ve bekleme sınırını izler. Portföy sıfırlaması eski
gözlemleri yeni dönemden ayırır.

Aynı hesaptaki her öneri bir kez sayılır. Gerçek karşılığı olanlar, deneyler, gerçekleşmeyen
emirler, açık işlemler ve sonucu belirsiz kapanışlar dışarıda kalır. TP ve stop sayımları
çıkış nedeninden, kazanç ve kayıp sayımları ise masraflar sonrası R işaretinden gelir.
Birlikte engelleyen kurallar tek grup olarak gösterilir. Aynı dönemin farklı piyasa koşulları
ve işlem sayıları sonuçları etkiler. Rapor tek başına kuralı zayıflatmaz, değiştirmez veya silmez.

## Alternatif giriş

Ajan futures_lessons aracına yalnız replay_id göndererek aynı hesabın elenen bir önerisini
tekrar sınayabilir. İlk limit ve stopa doğru mesafenin dörtte biri kadar daha iyi ikinci limit
aynı miktar, ilk stop ve hedefle karşılaştırılır. Her ikisinin R birimi ilk stop mesafesidir.
İlk 1.000 kapanmış bir dakikalık mum kullanılır. Arada boşluk varsa sonuç verilmez.
İlk kısmi dakikada yalnız kapanış kullanılır. Giriş ve hedef sırası belirsizse kâr yazılmaz.
Stop ve hedef birlikte görülürse stop önceliklidir. Dolum süresinin sonunu aşan bir mumdan
dolum çıkarılmaz. Açık, bekleyen ve dolmayan sonuçlar kâr veya zarar sayılmaz.

Bu karşılaştırma giriş farkını incelemek için sabit çıkışları, güncel ücret ayarını ve
sanal kaymayı kullanır. Fonlama ve dinamik yönetim dahil değildir. Sonuç saklanmaz,
portföyü değiştirmez ve gerçek emir üretmez.
