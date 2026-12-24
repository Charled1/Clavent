# ADR-0080: Ajan kendi vadeli stratejilerini icat eder, sınar ve canlıda kanıtlar

Tarih: 2026-12-19 · Durum: kabul edildi · Önceki strateji laboratuvarının (7d97338b: dört hazır kuralın kıyası) yerini alır.

## Bağlam

İlk laboratuvar dört hazır kuralı geçmiş veride yarıştırıyordu. Kullanıcı kararı (2026-12-19): "ajan kendi kurallarını yapacak…
ne anlamı kalır o zaman agentin" ve "yaptığın iş kalite kokmalı". Ajanın kural icat etmesi kolaydır; zor olan, yüzlerce
denemenin en iyisinin çoğu zaman yalnız şans olmasıdır. Tasarımın işi ajana serbestlik verirken kullanıcıya şansı strateji diye
göstermemektir.

## Karar

1. **Kural dili.** Ajan giriş koşulunu küçük bir dille yazar (`close > highest(20) and btc.close > btc.ema(200)`). Dil bizim
   ayrıştırıcımızdır; kod çalıştırmaz, uzunluğu ve derinliği sınırlıdır. Her değer yalnız o ana kadar kapanmış mumlardan gelir.
   Çıkışlar sabit biçimlidir: stop ATR katı, hedef R katı, süre sınırı.
2. **Mühürlü sınav.** Geçmişin ilk %70'inde istediği kadar dener (`futures_lab`). Son %30 mühürlüdür: bitmiş strateji orada
   bir kez sınanır (`futures_strategy`), ajan yalnız geçip geçmediğini ve nedenini öğrenir, sayıları öğrenmez. Aynı kural ya
   da aynı işlemleri açan kopyası ikinci kez giremez; günde en çok 4 sınav.
3. **Canlı deneme.** Geçen strateji canlı fiyatla sanal işlem açar. En az 20 kapanmış işlemden sonra, sınav ve canlı
   işlemlerin ortalaması şansla açıklanamayacak kadar yüksekse kanıtlanır. Aynı gün açılan işlemler tek sayılır (birlikte
   hareket ederler) ve çıta son bir ayda girilen sınav sayısıyla yükselir.
4. **Kanıt kalıcı değildir.** Son 60 canlı işlem izlenir. Kanıt belirgin biçimde kaybolursa strateji denemeye döner; canlıda
   kaybeden, testlerinden çok daha derin düşen ya da 120 günde karara varamayan emekli olur.
5. **Sinyal emir değildir.** Yalnız kanıtlanmış stratejinin taze sinyali (10 dk) öneriye dönüşür; aynı emir kapısından geçer,
   aynı kartla gelir ve gerçek emir yine parmak izi ister.
6. **Ajanın zamanı.** Tarama açıkken ve üçten az strateji çalışırken günde bir kez "atölye" çalışması başlar; kullanıcı sayfadan
   da başlatabilir. Atölye yalnız dört aracı kullanabilir; öneri, emir ve sanal pozisyon araçları yoktur.
7. **Model olmadan izleme.** Canlı izleme ve karar saf koddur, modele gitmez. Mum kapanmadıkça ağa çıkmaz. Uyuyan telefon
   kaçırdığı mumları sonradan sayar ve uyanık kalan telefonla aynı işlemleri bulur.
8. **Fiyat kaynağı.** Mumlar her zaman gerçek piyasadan, anahtarsız uçtan okunur; demo hesabın fiyatları strateji sınamaz.
   Komisyon, kayma ve fonlama (aleyhte varsayılarak) düşülür.
9. **Ekran.** Kokpitte "Stratejiler": son 30 günün canlı sonucu (emekli olanlar dahil), kaç sınavdan kaçının geçtiği, çalışan
   stratejiler ve Clavent'in defteri (geçen, kanıtlanan, elenen ve nedenleri). Ayrıntıda üç aşamanın sayıları yan yanadır ve
   ortalama, şansla açıklanabilecek bölgeyle birlikte çizilir.

## Sonuçlar

- `futures.db` sürüm 3: `strategy` ve `strategy_trade` tabloları eklenir, eski satırlar değişmez.
- `Proposal.strategyId` isteğe bağlıdır; eski kayıtlar okunur.
- Çoğu gün sonuç "yeterince iyi bir şey yok" olacaktır; beklenen budur. Kanıtlanmış strateji kazanç güvencesi değildir.
- Günlük arama bir model çalışması harcar; tarama kapalıyken hiçbiri çalışmaz.
