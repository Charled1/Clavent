# ADR-0094 · Strateji sürümlerinin yarışı

20 Aralık 2026 · ADR-0080 ile birlikte uygulanır.

## Bağlam

Çalışan bir strateji canlıda zayıflığını gösterir: geç çıkar, yatay piyasada kaybeder. Ajan bunu görüp küçük bir
değişiklik yazabilir. Her değişiklik yeni bir şans denemesidir. Yeterince sürüm denenirse biri yalnız şansla öne geçer.
Ayrıca sürümü yazan ajan, ana stratejinin son işlemlerini görmüştür. Geçmiş veri ona artık tarafsız kanıt sunmaz.

## Sürüm

`futures_strategy` aracı `parent_id` alır. Verilmeyen alanlar ana stratejiden gelir. Giriş koşulu, çıkışlar ve yeni
`regimes` alanı (RANGE, UP, DOWN, SHOCK) değişebilir. Coinler ve mum süresi aynı kalır. Rejim, sinyal mumu ve öncesinden
hesaplanır. Rastgele giriş karşılaştırması rejim filtresini bilmez.

Sürüm önce çalışma bölümünde ana stratejiden fazla kazanmalıdır. Karşılaştırma, iki kuralın da çalışma bölümünde kalan ortak
aralıkta yapılır. Sonra aynı mühürlü sınava bir kez girer. Günlük sınav sınırı ve toplam strateji sınırı değişmez. Aynı anda en
çok iki sürüm aynı stratejiyle yarışır.

## Yarış

Ana strateji ve sürüm, sürüm kaydedildikten sonra kapanan aynı canlı mumlarda sanal işlem açar. Önceki işlemler sayılmaz.

- Zaman, iki tarafın en uzun işlem süresinden kısa olmayan günlük bloklara ayrılır. Bir blok, içinde açılan her işlem kapanmış
  olmak zorunda kalınca değerlendirilir. Böylece yalnız hızlı kapanan işlemler öne alınmaz.
- Bir coinin sonucu bir tarafta bilinmiyorsa o blokta iki taraftan da çıkarılır. Bir taraf eski işlemini tutuyorsa coin, iki taraf
  da boşaldıktan sonra başlayan blokta katılır. Yedi günden uzun süredir mum gelmeyen coin yarışı bekletmez.
- Bloktaki bütün coinler tek gözlemdir, çünkü birlikte hareket ederler. İki tarafın aynı sonucu aldığı blok kanıt sayılmaz.
- Karar yalnız 15, 25, 40, 60 ve 90 farklı blokta verilir. Her mumda bakıp ilk üstünlükte durmak şansı seçerdi.
- Sürüm, blok başına R farkında tek yönlü eşleştirilmiş t sınırını aşmalıdır. En iyi blok çıkarıldığında da önde olmalı,
  en az 20 işlem açmış ve kendisi kazanmış olmalıdır.
- Ailenin j. denemesi 0,05 / (j × (j + 1)) hata payı alır, bu pay beş karara bölünür. Payların toplamı hiçbir zaman 0,05'i
  geçmez. Sonraki denemeler süren bir yarışın çıtasını değiştirmez. Sınavda kalan ve bırakılan sürümler de denemedir.
  15 blokta gereken fark, ilk denemede standart hatanın yaklaşık 3 katı, beşincide 4,3 katıdır.
- İkinci karardan itibaren geride olan, doksan blokta veya 240 günde geçemeyen sürüm elenir. Tek başına kaybeden sürüm
  öteki stratejiler gibi emekli edilir.

Sınır, blokların yaklaşık bağımsız olduğunu varsayar. Piyasa değişimleri bloklar arasında ilişki bırakabilir. Sonuç
gelecekteki üstünlüğü garanti etmez.

## Yer değişimi

Yarışan sürüm kanıtlanmış sayılmaz, sinyali öneriye dönüşmez. Ana strateji bu sürede değişmeden çalışır. Kazanan sürüm
onun yerini alır, ana strateji emekli olur. Ana strateji kanıtlanmışsa sürüm kendi kanıtını da taşımalıdır. Sürümün
kanıtında sınav sonucu sayılmaz, yalnız kendi canlı işlemleri sayılır ve çıta ailenin deneme sayısıyla yükselir.

Ana strateji yarış bitmeden kaybedip çekilirse en eski sürüm onun yerinde yeniden denemeye başlar. Kanıtı yoktur, sinyal
göndermez. Öteki sürüm bundan sonra onunla yarışır ve bu yeni bir deneme sayılır. Ajan, sürümleri yarışan stratejiyi emekliye
ayıramaz. Kullanıcı ayırabilir.

## Ajanın zamanı

Atölye günde bir çalışma sınırını korur. Yarışan sürümler çalışan strateji sayısına katılmaz. Üç strateji çalışırken
atölye haftada bir, ancak en az 20 canlı işlemi olan ve sürümü yarışmayan bir strateji varsa açılır. Altı etkin strateji
sınırı dolunca açılmaz. Araç listesi değişmez.

## Sonuçlar

- `Strategy.lineage` ve `StrategyPlan.regimes` isteğe bağlıdır. Eski kayıtlar okunur, tablo şeması değişmez.
- Emir kapısı, kullanıcı ayarları, otomatik giriş izni ve onay akışı değişmez. Yarış emir göndermez.
- Yarış saklanan mum sonuçlarından hesaplanır. Uyuyan telefon uyanınca aynı karara varır.
- Çoğu yarış yer değişimiyle bitmeyecektir. Beklenen budur.
