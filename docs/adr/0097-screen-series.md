# ADR-0097: Seri eller, tek çağrıda birden çok ekran adımı (`screen_do`)

Tarih: 2026-12-22 · Durum: kabul edildi · ADR-0009 ve ADR-0064/0065'i genişletir

## Bağlam

Her dokunuş ayrı bir model turudur: model okur, bir adım seçer, araç çalışır, ekran geri gider. Yolu belli işlerde (uygulamayı
aç, ara, yaz, sonuca dokun) zamanın çoğu telefonda değil turlar arasında geçer. NVIDIA NOCA (arXiv 2612.29645) aynı sorunu tek
duruma bağlı 1–20 sıralı eylem ve ilk belirsizlikte durma ile çözüyor.

## Karar

1. **`screen_do` 1–20 adım alır:** `open`, `tap`, `type`, `scroll`, `key`, `wait`. Bütün liste önce denetlenir; hatalı bir adım
   varsa hiçbiri çalışmaz.
2. **Hiçbir adım politikayı atlamaz.** Her adım var olan aracı (`app_open`, `screen_tap`, `screen_type`, `screen_scroll`,
   `screen_key`) `McpHandler.call` üzerinden çağırır. Hardline, finans engeli, sahip denetimi, adım bütçesi, duraklatma ve denetim
   kaydı adım başına çalışır.
3. **Her adım taze bir okumaya bağlıdır.** Hedef, adım anında ekranda aranır; görünmesi kısa süre beklenir. Eşleşme tam ad ya da
   tam kelimedir ve tek olmalıdır. Öğe kimliği yalnız serinin başladığı uygulamadan hiç çıkılmadıysa geçerlidir, çünkü kimlikler
   uygulama değişince baştan verilir.
4. **Tahmin yok, durma var.** Hedef yok ya da birden çok, ekran değişmedi, beklenmedik uygulama, `expect` görünmedi, sonuç
   bilinmiyor, 60 saniye doldu: seri orada durur, kaç adımın yapıldığını ve son ekranı döndürür.
5. **Onay.** Sor kipinde kart serinin bütün adımlarını listeler; evet, o adımların olağan sorusunu da yanıtlar
   (`TaskCalls.Series`). Kart görülmediyse (süreli izin, sessiz pencere) kapsama yalnız kartın ait olduğu uygulamadaki ekran
   adımlarıdır. Gönderme, "hep sor", başka uygulamanın sor kuralı ve tekrar uyarısı kapsanmaz.
6. **Seri içinde kart açılmaz.** Kendi kartını isteyen adım çalışmaz; seri durur, model o adımı tek başına çağırır ve kart o
   zaman çıkar. Tam onay kipi bugünkü gibi kart göstermeden yanıtlar. Görev izin listesi her adımı ayrıca denetler.
7. **Bekleme ölçüye bağlıdır.** Ara adımlarda ekran olayları izlenir: değişiklik görülüp kısa bir sessizlik olunca sonraki adıma
   geçilir, karar modeli ve tam ekran metni yalnız sonda çalışır. Tek adımlı araçların sonucu aynıdır; yalnız yoklama aralığı
   yerine kalan sessizlik süresi beklenir.

## Sonuçlar

- Özel çizilen ekranlar (oyun, harita) kapsam dışıdır; koordinat adımı yoktur. Bunlar tek tek araçlarla yapılır.
- Yarıda duran seri `CHANGED` ve `UNVERIFIED` döner: aynı seri, ekran yeniden okunmadan tekrar edilemez.
- Günlüğe yalnız adım sayısı ve süreler yazılır, hedef ya da metin yazılmaz.

## Ek (2026-12-22): cihazdaki ilk ölçümden sonra

Gerçek telefonda 10 zararsız görev, aynı istek bir kez tek tek araçlarla, bir kez `screen_do` ile yaptırıldı. İki çift ölçüm hatası
yüzünden sayılmadı (5, 7). Kalan 8 çiftte toplam 425 sn yerine 332 sn (%22 kısa); 4 görev hızlandı, 4 görev yavaşladı. Çok dokunuşlu
işlerde (hesap makinesi) süre yarıya indi, tek sayfalık işlerde kazanç yoktu. Zamanın çoğu dokunuşta değil hazırlıkta geçiyordu.
Buna göre:

1. **`screen_do` baştan yüklü gelir** (`ToolMeta.ENTRY`). Aranması bir tur tutuyordu ve model kendiliğinden seçmiyordu; sistem
   metni de artık yolu belli adımları tek seride istemesini söyler.
2. **Uygulama notları istekle birlikte gelir** (`plugin-guard/app-notes.js`). Model `~/knowledge` içinde dosya aramaz. Yalnız
   uygulamanın getirdiği dört not, motor açılırken bir kez okunur; klasöre sonradan yazılan bir dosya not sayılmaz.
3. **`collect` adımı** ekrandaki listeyi başından sonuna okur, her satırı bir kez döndürür. Satırlar metne göre değil listedeki
   yerine göre ayrılır (aynı saatte iki alarm iki satırdır). Yeri bildirmeyen listelerde sayfalar ortak satırlarından birleştirilir;
   atlanan satır varsa "liste tam değil" denir. Yalnız son adım olabilir, en çok 200 satır. Önce `screen_read`, her kaydırmada
   `screen_scroll` politikadan geçer; finans uygulamasında bu yüzden yalnız o an görünen satırlar okunabilir.
4. **Oynatılan kayıtlı yol yeniden yapılmaz.** Devir notu adımların yapıldığını ve tekrarlanmayacağını söyler.
5. **Canlı pencere kendiliğinden açılır**, klavye açıkken de kalır; ekran değiştikçe saniyede en çok 4 kare çizilir.

## Ek 2 (2026-12-22): ikinci ölçüm

Aynı görevler araç adı verilmeden, tek denemeyle yeniden yaptırıldı. İki ölçümde de geçerli 7 görevde toplam: tek tek araçlarla 359 sn,
`screen_do` istenerek 316 sn, bu sürümde 263 sn. Model `screen_do`yu kendisi seçti; alarm listesi (114 satır) 2 adımda sayıldı. Görev
başına bir deneme var ve kayıtlı yollar bazı görevleri kısalttı, sayılar bu yüzden kabadır. Çıkan aksaklıklara göre:

1. **Kayıtlı yol yalnız kendi isteğine oynar.** "48×17+6" isteğine "125÷5, 9×9" yolu oynatılmıştı. Rakam tuşuna basmak artık
   yazı yazmak gibi sayılır ve yola girmez; ilk istekten gelen bir ad yeni istekte yoksa yol önerilmez. Eski yollar da bu süzgeçten geçer.
2. **`tap` hedefini listede kendisi arar.** Adı verilen hedef 0,8 sn (uygulama açıldıysa 1,5 sn) görünmezse liste en çok 8 sayfa aşağı
   kaydırılır. Her kaydırma politikadan geçer; ret, başka uygulama veya liste sonu aramayı bitirir. `timeoutMs` verildiyse önce o süre
   beklenir, çünkü hedefin sonradan geleceğini söyler.
3. **Yalnız kaydırmadan oluşan çağrı tekrar sayılmaz**; okumaların sınırına (turda 8) bağlıdır.
4. **Yarım kalan seri "ekranı yeniden oku" demez**, güncel ekran sonucun içindedir. Doğrulanmamış işareti ve aynı seriyi yeniden
   göndermeme kuralı kalır.
5. Sohbetteki adım satırı serinin adımlarını yazar.
6. Hedefsiz `wait` geçerlidir ve ekranın durulmasını bekler (0,5 sn değişmeyen ekran, en çok `timeoutMs`). Model bunu sık yazıyor, bütün seri geri
   dönüyordu.

Bu sürümde telefonda (birer deneme): hesap makinesi 56,7 → 35,7 sn, pil 45,6 → 21,2 sn (kayıtlı yolla), hava durumu 14,4 sn; aşağıda kalan
"Ek ayarlar" satırını seri tek çağrıda buldu.
