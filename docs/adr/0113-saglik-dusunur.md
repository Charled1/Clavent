# ADR-0113: Sağlık alanı kendi normalini, bağları ve küçük denemeleri telefonda hesaplar

Tarih: 2026-12-23 · Durum: Yedi dilimin hepsi kodlandı (2026-12-24), telefonda ve gerçek kayıtla denenmedi · ADR-0045 (sağlık), ADR-0100 (ikinci zihin) üzerine · Maket: `docs/design/leap/maketler-12-saglik.html`, öneri: `docs/design/leap/saglik-oneri.md`
`PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez. Yeni bağımlılık ve Room şema değişikliği yoktur.

## Bağlam
Alan ölçümleri saklıyor ama anlamını söylemiyor. Uygulamadaki genel eşikler sağlığa uymuyor (`shifts` en az %20 değişim ister), her hafta bütün çiftlere yeniden bakmak
rastgele veride yılda yaklaşık 2 yanlış bağ üretiyor (benzetim), saatle manşon aynı ortalamaya giriyor. Çok yüksek bir ölçümde kullanıcı sınır yazmadıysa uygulama susuyor.

## Karar
- **Kıyas kişinin kendi günleridir.** Bant son 56 günün onda bir ile onda dokuz arasıdır, en az 10 kayıt ister. Tek gün için bildirim yoktur.
- **Kaynaklar ayrılır.** Saatten gelen tansiyon kaydedilir ama banda, bağa, denemeye ve doktor ortalamasına girmez.
- **Yalnız sekiz bağ aranır** ve iki sınav vardır: 84 günde en az 28 ortak gün, ilişki en az 0,35, BH %10; sonra en az 21 yeni günde aynı yönde doğrulama. İlk şüphe söylenmez.
- **Yerinden oynama** da aynı düzendedir: 14 güne karşı 42 gün, ölçüm başına anlamlı en küçük fark, 14 yeni günde doğrulama.
- **Yanlış cümle bütçesi testtir.** Rastgele veride bağ yılda en çok 0,1; toplam yılda en çok 1. Eşik değişikliği bu testi geçmeden giremez.
- **Deneme** birer haftalık bloklarla, sırası yazı turayla, varsayılan dört haftadır. Ara sonuç gösterilmez; "yaradı", "değiştirmedi", "söyleyemem" dışında sonuç yoktur. Konular kapalı listedendir;
  ilaç, doz, takviye ve doktorun verdiği düzen giremez. Ajan yalnız taslak hazırlar, başlatmak ekrandaki dokunuştur.
- **Düzeni ajan değiştirebilir** (kullanıcı kararı): ölçüm haftasının sıklığı ve günü, sıradaki denemenin konusu, süresi ve saati ajanın aracıyla değişir; kullanıcıya söylenir ve geri alınır.
  Başlangıç: ayda bir ölçüm haftası, ilk deneme dört hafta 23:30. Süren denemenin düzeni ortada değişmez; ajan onu ancak bitirip yenisini önerebilir. Tehlikeli ölçüm sınırları buna girmez.
- **Tehlikeli ölçüm kuralı kodda sabittir.** Tansiyon 180 ya da 120, oksijen 92, şeker 70 ve 240. Model yazmaz, ayar ve araç kapatamaz.
  Kullanıcı kararı: "doktorunu ya da 112'yi ara" uyarısı **art arda en az üç** sınırı aşan ve **güncelliği kanıtlı** ölçümden sonra çıkar. Güncel: ölçüm saati şimdiden en çok
  30 dakika önce, üçü birbirinden en az bir dakika arayla ve hepsi o anda girilmiş ya da saatten o anda gelmiş. Sonradan girilen, tarihi eski ya da saati bilinmeyen kayıt sayılmaz.
  Aradaki sınır altı ölçüm sayımı sıfırlar. İlk ve ikinci ölçümde yalnız "beş dakika otur, yeniden ölç" yazar; altında her zaman "göğüs ağrısı, nefes darlığı, bilinç bulanıklığı varsa
  üçüncü ölçümü bekleme, 112" satırı durur.
  ADR-0045'in "varsayılan sınır yok" kararını yalnız bu liste için değiştirir. Liste yayından önce bir hekime okutulur.
- **Sayılı cümleler kalıptır.** Teşhis, hastalık adı ve ilaç öğüdü kalıplarda yoktur; yasak sözler testlidir.
- **Manşon elle girilir** (kullanıcının aleti bağlanmıyor). Giriş en fazla iki dokunuş ve iki sayı olmalı; aletin ekranının fotoğrafı da okunur, sayıyı kullanıcı onaylar.
- **Alan izni sohbette de geçerlidir** ve parametriktir: varsayılan "Telefonda", isteyen "Modelle" seçer (kullanıcı kararı). Sağlık "Telefonda" iken `health_query` sayı döndürmez; kartı telefon çizer, modele kartın gösterildiği söylenir.
- **Saklama.** Bekleyen şüpheler ve denemeler, sağlık kayıtlarının Keystore anahtarıyla şifreli dosyadadır. Günlüğe yalnız sayaç yazılır.

## Seçenekler
- Bugünkü `links` ile devam: ucuz, ama yanlış cümle sayısı kabul edilemez.
- Yorumu modele bırakmak: sayılar telefondan çıkar, aynı veriye iki kez iki ayrı şey söylenebilir. Seçilmedi.
- Önce ve sonra karşılaştırması: kurması kolay, yavaş kaymayı %18 ihtimalle başarı sanıyor (benzetim). Seçilmedi.

## Sonuçlar ve sınırlar
- Ajan bilerek geç konuşur. İlişki 0,5 olan bir bağ ortalama 26 haftada söylenir; ölçüm haftada beş günden seyrekse hiç söylenmeyebilir.
- Dört haftalık deneme yaklaşık 8 mmHg'den küçük farkı göremez, ekran bunu baştan yazar.
- Bağ neden göstermez, deneme de kör değildir: kişi ne yaptığını bilir. İkisi de ekranda açıkça söylenir.
- Rakamlar uydurma veriyle yapılan benzetimden gelir; Kotlin testi ve gerçek kullanım doğrulayana kadar kesin sayılmaz.
- **Saatten veriyi ajan okur** (kullanıcı kararı, 2026-12-23: Gadgetbridge kullanılmıyor, herkesin saati farklı). Belirli bir saate ya da uygulamaya bağlı kod yazılmaz.
  Ajan, saatin kendi uygulamasının ekranında hangi sayının nerede durduğunu bir kez öğrenir ve kayıtlı yol olarak saklar; sonraki okumaları telefon bu yolla modele gitmeden yapar.
  Böylece "sayılar modele gitmez" ayarı bozulmaz. Öğrenme sırasında ekrandaki sayılar modelden geçer; bu, ilk seferde kullanıcıya söylenir ve izni alınır.
  Ekran değişip yol tutmazsa sayı yazılmaz, ajan yeniden öğrenmeyi önerir. Okunan her değer ölçümün kendi saatini de taşır; saati okunamayan değer "güncel" sayılmaz.

## Ek (2026-12-24): kod yazılırken netleşenler

**Tehlikeli ölçüm.** "Güncel", ölçüm girilirken saatinin en çok 30 dakika eski olmasıdır; art arda sayılan ölçümlerin arası da en çok 30 dakikadır.

**Ölçüm haftası.** İlk gün hiçbir ortalamaya girmez, sabah ve akşam ayrı tutulur, gece yarısından sonraki ölçüm önceki akşama yazılır. Ajanın değiştirdiği düzenin eskisi
saklanır; kullanıcı "geri al" ya da "böyle kalsın" diyene kadar ekranda durur.

**Paylaşım.** Sağlık "Telefonda" iken sohbetteki kartı telefon çizer. Ajanın kendi yazdığı aletlere de aynı kural uygulanır: sayı döndüren sağlık araçlarını kullanamazlar.

**Bağ ve yer değiştirme.** Uydurma rastgele yıllarda bağ yılda 0,035–0,09, yer değiştirme 0,08–0,86 kez yanlış söylendi; toplam 1'in altında. İlişkisi 0,5 olan bağ yılların yüzde
99'unda, ortalama 13 haftada bulundu. Proaktif artık sağlık ile sağlık arasındaki bağları ve sağlık değişimlerini aramaz; bunları yalnız bu alan, iki sınavla söyler.

**Deneme.**
- Sıra dörtlü bloklarla çekilir (yeni, eski, eski, yeni ya da tersi); yavaş bir kayma böylece etki sanılmaz.
- Dördüncü bir sonuç eklendi: **"ters yönde gitti"**. Kötüye giden bir denemeye "söyleyemem" demek doğru olmazdı.
- Her haftada en az dört ölçülmüş gün yoksa ya da yeni düzene günlerin yarısından azında uyulduysa sonuç söylenmez.
- Hata payı 2, 4 ve 8 haftada 2,6 / 2,3 / 2,0 kattır. Dört hafta uzatma bir kez yapılır ve geniş payı korur. Etkisiz alışkanlığa "işe yaradı" deme oranı testte en çok yüzde 6'dır.
- 8 mmHg'lik gerçek bir fark dört haftada yaklaşık yarı yarıya, sekiz haftada yüzde 67–86 bulundu (benzetim).
- En çok iki kez bir hafta ara verilir; bölünen hafta baştan yapılır. Tehlike sınırını geçen iki ölçüm denemeyi bitirir.
- Deneme sürerken ölçüm haftası önerilmez. `health_trial` aracı sonucu ve ortalamaları modele vermez.

**Saatten okuma.**
- `health_watch` aracı yolu örnekle öğrenir: ajan ekranda gördüğü sayıyı, saatini ve yanındaki sabit adı söyler; telefon o sayının ada göre yerini saklar, sayıyı saklamaz.
- Hareketler `screen_do` adımlarıdır (ADR-0097); yalnız açma, dokunma, kaydırma, bekleme ve geri vardır, yazma yoktur. Her adım politikadan geçer. Araç, Otonom kipte de kart ister.
- İzin yalnız ekrandaki düğmeyle verilir. İzin geri alınınca öğrenilen yol silinir.
- Yerinde iki sayı varsa, ad ekranda yoksa ya da iki kez geçiyorsa hiçbir şey yazılmaz. Ad yoksa yol "kayboldu" sayılır ve yeniden öğrenme önerilir.
- Saati yazmayan bir değer aynı sayıysa ikinci kez yazılmaz; adım ve uyku yeni günde yeniden yazılabilir. İki aya da uyabilen tarih (05.08) okunmamış sayılır.
- Kendiliğinden okuma ayrı bir zamanlayıcı değildir; kullanıcı isterse sohbette sabah görevi kurulur.
- Yalnız yazısı erişilebilirlik ağacında olan uygulamalarda çalışır. Sayıyı resim olarak çizen bir saat uygulaması okunamaz.
