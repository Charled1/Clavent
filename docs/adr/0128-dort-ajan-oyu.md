# ADR-0128 · Gerçek işlem için dört ajanın oyu

ADR-0092'nin "en az 10 benzer kapanış" şartının yerine geçer; sıralamanın gerisi yürürlüktedir.

**Sorun.** Şart aynı coin, yön ve birebir aynı kurulum adıyla 10 sonuç istiyordu. Kurulum adını model serbest yazdığı için
sayı dolmadı, otomatik giriş açık olduğu hâlde hiç gerçek işlem açılmadı.

**Karar (kullanıcı, 2026-12-26):** dört ajan oy verir, en az üç evet çıkarsa işlem normal riskle açılır.

- Tarama en iyi adayı seçer. Rejim, derinlik ve masraf elemeleri kalır. Aday, yarı yarıya kazanma
  varsayımıyla masraftan sonra ne bıraktığına göre sıralanır. Geçmiş sonuçlar kaç tane olursa olsun burada kimseyi elemez,
  ajanlara da verilmez: yalnız fikri ve piyasa verisini görür, kendi rollerinden oy verirler (kullanıcı, 2026-12-26). Emir kapısının eski R8c kuralı değişmedi.
- Yön, Risk, Piyasa ve Karşı taraf sırayla sorulur. Aynı sayıları görürler, birbirlerinin oyunu görmezler, hiçbir araçları yoktur.
- Yalnız açık bir `yes` evettir. Boş, bozuk veya geç cevap evet sayılmaz.
- Oylama bitince hesap, tarama anahtarı, önerinin süresi ve kaydı yeniden denetlenir. Emir kapısı (stop, günlük zarar, düşüş ve
  pozisyon sınırları, acil durdurma) canlı fiyatla yeniden çalışır; oylama hiçbirini geçemez.
- Oylama turda bir kez yapılır. Turun ilk fikri beş dakikayı geçerse öteki coinler beklenmez, o ana kadarkiler oylanır.
- Oylar ve gerekçeler öneriyle saklanır. Geçmeyen fikir sanalda izlenir, böylece her üyenin ne sıklıkta haklı çıktığı ölçülür.
- Kanıtlanmış stratejilerin sinyalleri (ADR-0080) ve sohbet önerileri oylanmaz.

**Bilinen sınır.** Üyeler aynı modeli kullanır, aynı yanlışı birlikte yapabilirler. Oy çokluğu kazancın kanıtı değildir.
Önerilen küçük deneme boyu ve ek zarar freni kullanıcı kararıyla eklenmedi. Her oylama dört ek model çağrısıdır.

## 2.0 sanal pilotu · 1 Ocak 2027 · #50

`PaperCouncil` yalnız sentetik verilerle çalışır. Dört koltuğun en az üçünden açık olumlu oy gerekir. Risk bu üçünden biri olmalıdır. Risk yanıtı yoksa, belirsizse veya olumsuzsa diğer üç olumlu oy yeterli sayılmaz. Aynı koltuğun iki kez oy vermesi kabul edilmez.

Oylamayı geçen fikir için fiyatın güncelliği, kullanıcı onayının kapsamı ve süresi, hesap, yön, miktar ve dokuz bağımsız denetim ayrıca sınanır. Sanal kayıt aynı kimlikle yalnız bir kez oluşturulabilir. `PaperCouncilTest` eski ve önerilen kararı aynı oylarla karşılaştırır. Bu pilot gerçek işlem yoluna bağlanmamıştır ve gerçek hesapta emir yetkisi vermez.
