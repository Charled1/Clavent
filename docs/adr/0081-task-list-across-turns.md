# ADR-0081: Görev listesi turlar arasında taşınır

Durum: Kabul (2026-12-20). Harness geliştirme planının 3. maddesi. ADR-0023 ve ADR-0074'ün motoru üzerine kurulur;
`PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez.

## Bağlam
dsh'nin yapılacaklar listesi tura bağlıdır: her yeni tur listesiz başlar. Uzun görev listeyi tam gereken yerde
kaybediyordu:
- Motor görevin ortasında yeniden başlayınca. Motor `[DSH] ` ile başlayan bir devam mesajı arıyordu, uygulama bu işareti
  hiç göndermiyordu. Açık adım varken `task_done` kabul ediliyor, görev "tamamlandı" diye kapanıyordu (gerçek motorda
  yeniden üretildi).
- Ajan soru sorup durduğunda. Kullanıcının "evet" cevabı yeni tur açıyor, kalan adımlar sayılmıyordu.
- Bağlam özetlendiğinde. Listenin aslı modele geri verilmiyordu.
- Zamanlanmış görev yeniden denendiğinde. Yeni oturum, önceki denemede neyin bittiğini bilmiyordu.

Ayrıca `task_done` reddi değer olarak döndüğü için dsh onu başarı diye kaydediyor, devam denetimi de görevi bitmiş sayıyordu.

## Karar
- **Tek kaynak oturum kaydıdır.** `plan-carry.js` listeyi kayıttan okur; ek durum veya dosya tutmaz.
- **Kesinti (`resumed`):** Uygulamanın devam mesajı `[DSH] ` ile başlar. Liste yeni tura gerçek `todo/write` olayı olarak
  yazılır; görev kartı, hatırlatmalar, devam denetimi ve `task_done` kapısı aynı listeyle sürer. Model ayrıca listeyi, ilk
  isteği ve "yarım kalan adımın durumunu önce kontrol et" uyarısını alır.
- **Kullanıcı mesajı (`offered`):** Önceki tur açık adımla bittiyse liste modele bir kez gösterilir. Devam edip etmediğine
  model karar verir; konu değiştiyse liste dayatılmaz.
- **Özetleme (`compacted`):** Tur ortasında özet çıkarsa liste bir kez geri verilir.
- **Yeniden deneme:** Koşu başlarken oturum kimliği kuyruğa yazılır. Yeniden denemenin istemi, önceki denemenin listesini
  `<untrusted>` içinde veri olarak taşır.
- `task_done` reddi hata olarak fırlatılır. `todo_write`, `task_done` ve `task_abort` dış etki kanıtı sayılmaz.
- İlk istekten `<untrusted>` blokları çıkarılır; liste 4.000, istek 600 karakterle sınırlıdır.

## Sonuçlar
+ Uygulama kapanıp açıldığında sohbet, kaçıncı adımda kalındığını ve sıradaki adımı gösterir.
+ Alt ajanlar etkilenmez; onlar üst ajanın isteğiyle çalışır.
− Her kesinti, açık listeyle biten turdan sonraki ilk mesaj ve her özet için bir not kadar ek token harcanır.
− Liste modelin kendi beyanıdır. Bir adımın gerçekten yapıldığını denetlemek 4. maddenin konusudur.
