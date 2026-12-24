# ADR-0109: Ajanın kendi yazdığı aletler

Durum: Kabul (2026-12-23). Maket: `docs/design/leap/maketler-9-eksikler.html`, öneri: `docs/design/leap/eksikler-oneri.md` 2. aşama.
Eksik defteri (ADR-0108) ve mini uygulama köprüsü üzerine kurulur; `PhoneTool`, `ToolResult` ve `PolicyEngine` arayüzleri değişmez.

## Bağlam
Bazı işler sık gelir ve kuruşu kuruşuna doğru olmalıdır (fiş bölmek, takvimde boş saat bulmak). Model bunları her seferinde baştan
hesaplar, bazen yanlış yapar. Küçük bir kod aynı işi hep aynı biçimde yapar ve sonucunu kendisi denetler.

## Karar
- **Alet bir kayıttır:** ad, ne yaptığı, girdiler, `run` kodu, `check` denetimi ve ulaşabileceği telefon araçlarının listesi. Denetimi
  olmayan alet kaydedilmez.
- **Oluşturma kullanıcının onayına sunulur, çalışma sunulmaz** (kullanıcı, 2026-12-23). Onay ekranda okunan metnin özetine verilir
  (`OwnTool.mark`); metin arada değişirse onay geçmez. Her yeni sürüm yeniden sorulur. Onaylanan aletin yaptığı kayıt ayrıca sorulmaz.
- **Bekleyen alet** ana ekranda, sohbet özetinde ve Proaktif › Seni bekleyenler'de kart olarak durur; karar yalnız
  Ayarlar › Düşünme › Kendi aletlerim sayfasında verilir. Ajanın onay veren bir aracı yoktur.
- **Liste koddadır** (`OwnToolRules`). Okuyan araçlar ile `budget_add`, `calendar_add`, `notify_user` dışında hiçbir araç girmez.
  `site_api_call` kullanıcının verisini okuyan bir araçla aynı alette olamaz; yoksa veri adres alanından dışarı çıkabilir.
- **Kurallar tek yerde uygulanır.** Aletin her çağrısı `McpHandler` ve `PolicyEngine`'den geçer (`TaskCalls.OwnTool` bağlamı). Onay
  katmanı (`OwnToolRule`) listedekine kartsız izin verir, listede olmayanı, parayı, dışarı gideni ve "her zaman sor" çağrılarını
  kartsız reddeder. Hardline, kapalı araç grupları ve uygulama erişimi önce karar verir.
- **Kod kapalı kutuda çalışır.** Ayrı süreç (`:owntools`), ekransız WebView, `default-src 'none'`, ağ ve dosya kapalı, kod bir worker
  içinde. Tek çıkış `phone.read` ve `phone.write`; ikisi de uygulamanın sürecinde yeniden denetlenir. İş bitince süreç kapanır.
- **Yazma en sona kalır.** `phone.write` yalnız not edilir; kayıt, aletin kendi denetimi sonucu kabul edince yapılır.
- **Sınırlar:** bir seferde bir iş, 60 saniye, 20 okuma, 5 kayıt, 20 bin karakter kod, en çok 40 alet, en çok 5 bekleyen.
- **Öneriden önce deneme:** ajan 5-10 örnek verir. Örnekler telefona dokunmadan denenir; biri tutmazsa alet kullanıcının önüne gelmez.
- **Kayıtlar** `files/own-tools/` altındadır. Ajanın dosya ve kabuk araçları oraya yazamaz (`DshApprovals.protectedPaths`). Son iki eski sürüm
  ve son 40 iş saklanır; kullanıcı eski sürüme döner, kapatır ya da kaldırır.
- **Araç listesi sabit kalır:** `own_tool_list`, `own_tool_call`, `own_tool_propose`. Yeni alet `tools/list`'i büyütmez.
- Uygulamayla iki alet gelir (fiş bölen, boş saat bulucu). Onlar da aynı onayı ister ve bir kez önerilir.

## Sınırlar
- Denetim her yanlışı yakalamaz; kodu ve denetimi aynı model yazar. Sayfada son işler ve durma nedenleri görünür.
- Aletin kodunu okumak kullanıcıya kalır. Bu yüzden listedeki kapılar koddan bağımsız olarak dardır.
- Aletler onaylarıyla birlikte yedeğe girer (ADR-0068 eki).
- Bir çalıştırma, kutunun süreci gerçekten kapanınca biter. Android, eskisi kapanırken istenen yeni kutuyu çökmüş sayıp 1-4 saniye bekletiyordu (öykünücüde ölçüldü).

## Ek (2026-12-23): gece kendiliğinden yazma (3. aşama)
- **Ne zaman:** eksik defterindeki bir iş iki kez olmamışsa ve onu küçük bir alet kapatacaksa. Gece 02-05, şarjda, telefon boştayken;
  gecede bir iş, haftada en çok iki alet (ayar 0-3, 0 = kapalı). Kullanıcı sayfadan "Şimdi yaz" da diyebilir.
- **Nasıl:** araçsız, ayrı bir model isteği üç blok döner (kayıt, `run`, `check`). Aynı gecede en çok üç taslak denenir; tutmayan
  örnekler sonraki taslağa yazılır. Model telefona hiç dokunmaz.
- **Dış metin gitmez:** defterdeki `<untrusted>` bölümler isteğe girmeden silinir. Yalnız işin adı, denenen yollar ve durma nedeni gider.
- **Kuru deneme:** örnekler kapalı kutuda, uydurma cevaplarla denenir; kayıt yapılmaz. Örneklerin hepsi tutmalı.
- **Kör denetim geçmez:** denetim, başka bir örneğin sonucunu da kabul ediyorsa alet sayılmaz (`blindSpots`).
- **Yalnız biçimi bilinen araçlar okunur:** gece yazılan alet `OwnToolFormats`'taki araçlardan okur. Bu biçimler testlerle gerçek araçların
  cevabına bağlıdır (takvim, fon, sağlık). Belge, resim ve dosya düz metindir; içeriği her seferinde başkadır.
- **Vazgeçme:** üç gece tutmayan iş bırakılır ve güncelleme listesine nedeniyle geçer. Yarım alet kullanıcıya gösterilmez.
- **Onay değişmez:** tutan alet öneri olarak bekler; gece yazıldı diye kendiliğinden açılmaz.
- Kayıt `files/own-tools/night/bench.json` içindedir: hangi gece, kaç örnek tuttu, neden durdu, ne kadar sürdü.

## Ek (2026-12-23): ölçme, geri dönüş, dinlenme (4. aşama)
- Kullanılan sürüm son 10 işinde üç kez durursa mağaza, kullanıcının daha önce onayladığı bir önceki sürüme döner. Yeni onay gerekmez,
  çünkü o metin zaten onaylıdır. Yalnız geriye gidilir; iki bozuk sürüm arasında gidip gelinmez. Bozuk sürüm silinmez.
- Kullanıcı bir sürümü kendisi seçerse sayım o andan başlar (`OwnShelf.since`).
- Dönülecek sürüm yoksa alet açık kalır; sayfa ve `own_tool_list` sık durduğunu söyler, ajan düzeltilmiş sürüm önerebilir.
- 60 gün işi olmayan alet "dinleniyor" sayılır: listede sona gider, silinmez, ilk işte uyanır. Kullanıcının kapattığı alet dinlenen değildir.
- Bilinen sınır: aletin yanlış girdiyi haklı olarak reddetmesi de durma sayılır. Bedeli küçüktür: eski sürüm de onaylıdır ve kullanıcı geri alabilir.
