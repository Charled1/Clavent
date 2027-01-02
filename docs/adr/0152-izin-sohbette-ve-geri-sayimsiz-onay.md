# ADR-0152: İzin sohbette istenir, sohbetteki onay geri saymaz

Durum: kabul · 2027-01-02 · Kullanıcı kararı

## Sorun
- "Yarın ne zaman boşum?" diye sorulunca ajan izin olmadığını söyleyip kullanıcıyı Ayarlar'a yolluyordu; soru orada ölüyordu.
- Onay kartı 60 saniye sonra kendiliğinden "hayır" oluyordu. Kullanıcı o an ekranda değilse iş yapılmıyordu.

## Karar
1. **İzin kartı.** `calendar_free` ve `calendar_events` izin yoksa `PERMISSION_CARD calendar` satırı döndürür. Kartı model değil
   uygulama çizer: "Takvim izni ver", "Saatleri ben söyleyeyim", "Vazgeç". İzin yalnız okuma içindir.
2. **Hiçbir çağrı beklemez.** Tur biter. Kart konuşmanın kaydından çizilir, bu yüzden süresi yoktur ve uygulama kapansa da durur.
   İzin gelince uygulama aynı sohbete görünmeyen bir "devam et" yollar ve araç takvime **yeniden** bakar; eski saat kullanılmaz.
3. **Bir kez.** İkinci cevap gelince kart gider. İzin başka yerden verildiyse kart "Devam et" der, kendiliğinden model çağırmaz.
4. **Hayır hayırdır.** Vazgeçilen izin o gün yeniden istenmez. Android artık sormuyorsa kart uygulamanın ayar sayfasını açar.
5. **Arka plan işi** kart göstermez; bakamadığını söyler. Dış içerik kart çizdiremez: satır yalnız sonucun en başında sayılır.
6. **Sohbetteki onay geri saymaz** (`TaskCalls.Patient`). Dur, yeni tur ya da kullanıcının cevabı bitirir.
7. **Geri sayanlar:** ekran dokunuşu, uygulama açma, kilit ve para. Bunlar yalnız o an doğrudur; ekran araçları beklerken telefonu
   herkes için tutar. Süre dolarsa iş yapılmaz, "Tekrar iste" çıkar.
8. Yalnız cevap bekleyen sohbet öteki işleri durdurmaz (`ClaventApp.chatWorks`).

## Sınırlar
- Uygulama onay kartı açıkken ölürse kart saklanmaz: iş yarım kalmış sayılır, "Devam et" denince onay yeniden sorulur. Eski bir
  "evet" böylece hiç kullanılmaz.
- Sohbet dışından gelen çağrı (kart çizecek yeri olmayan) eski pencereyle ya da aracın kendi cevabıyla sürer.

## Ek: izin onaydan önce sorulur
- Dosya, SMS, arama kaydı, rehber ve takvime yazma da aynı kartı kullanır (`PermissionGate.kindOf`).
- `PolicyEngine` eksik izni **onaydan önce** söyler: yapılamayacak iş için "evet" istenmez. İzin onayın yerine geçmez; iş
  sürünce onay yine sorulur.
- Okuyan dosya aracı için okuma izni yeter; kart ikisini birden ister.

## Ek 2: Android'in sormadığı izinler
- Bildirimler, ekran (erişilebilirlik) ve kullanım süresi için Android'in soru penceresi yoktur; yalnız kendi ayar sayfasında açılır.
  Kart aynıdır, düğmesi o sayfayı doğrudan açar. Kullanıcı dönünce izin açıksa iş kendiliğinden sürer.
- Dönüldüğünde hâlâ kapalıysa kart "kısıtlanmış ayar"ın nasıl açılacağını söyler ve uygulama sayfasını da açabilir.
- Ekran hizmetini başka bir araç kısa süre tutuyorsa kart çıkmaz: kullanıcının açacağı bir şey yoktur.
- Kullanım süresinde Shizuku hazırsa araç izni eskisi gibi kendisi açar, önce sorarak.

## Denendi (emülatör, sahte model, 2 Ocak 2027)
- Soru → kart → uygulama kapatılıp açıldı → kart duruyor → Android izni → aynı soru kendiliğinden cevaplandı, bir kez.
- Android'de "izin verme" → kart uygulamanın ayar sayfasını gösterdi. "Saatleri ben söyleyeyim" yazı alanını doldurdu, o gün bir daha sorulmadı.
- Dosya yazma onayı 70 saniyeden uzun bekledi. Kart açıkken uygulama kapatıldı: hiçbir şey yazılmadı, "Devam et" ile yeniden soruldu.
- Gerçek telefonda ve TalkBack ile denenmedi.
- Dosya izni yokken dosya yazma: önce izin kartı, Android izni, iş kendiliğinden sürdü, **sonra** yazma onayı; evetten sonra dosya yazıldı.
- Ön sayfadaki "Takvim izni ver" Android'in sorusunu açtı; izin gelince sayfa günü kendisi yeniledi.
- SMS, arama, rehber ve takvime yazma kartları yalnız testle denendi.
- Bildirim erişimi: ayar sayfasından açmadan dönünce kart görünür kaldı ve "Hâlâ kapalı" dedi. Erişim açılıp dönülünce soru kendiliğinden cevaplandı.
  Dönüşü kart değil sohbet ekranı bekler: listeden kaymış bir kart dönüşü duymuyordu.
