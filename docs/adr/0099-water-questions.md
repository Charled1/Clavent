# ADR-0099: Su: telefon sorar, miktarı yalnız kullanıcı yazar

Tarih: 2026-12-22 · Durum: kabul edildi · ADR-0045 (sağlık alanı) üzerine · Maket: `docs/design/leap/maketler-1.html`, "Su" (onaylı)

## Bağlam

Kullanıcı: "hergün su içiyorum kaydetmeyi unutuyorum." Bugüne kadar su yazmak için uygulamayı açıp karoya dokunmak ya da sohbette söylemek
gerekiyordu.

## Karar

1. **Soru bildirimi:** "Yanında su içtin mi?" ve üç düğme (1 bardak, 2 bardak, İçmedim). Uygulama açılmaz.
2. **Saatler kayıtlardan öğrenilir** (`WaterPlan`, model yok). Son 28 günde en az 3 ayrı günde su yazılan saatin 20 dakika sonrası; en çok 3
   saat, aralarında en az 2 saat. İkiden az saat biliniyorsa 13:30 ve 17:30 tamamlar. Son bir saatte su yazıldıysa ya da hedef dolduysa
   sorulmaz. Soru 90 dakika sonra kendiliğinden kalkar.
3. **Akşam sorusu** 21:15'te (sessiz saat daha erken başlıyorsa ondan 45 dakika önce), gün en az 2 bardak eksik görünüyorsa. "Genelde N
   içiyorsun" yalnız son iki haftada en az 3 yazılı gün varsa söylenir; N ortadaki günün miktarıdır. Açılan sayfada genel miktar
   önceden işaretlidir, kaydet düğmesine basmadan hiçbir şey yazılmaz.
4. **Akşam eklenen miktar ayrı kaynakla yazılır** (`day_fill`, ekranda "gün sonunda tamamlandı"). Toplama girer, soru saatlerini öğretmez.
5. **Ana ekran parçası:** dolan bardak, bugünün miktarı, son kayıt saati ve "+1 bardak". Var olan `RemoteViews` yolu; yeni bağımlılık yok.
6. **Bıktırmaz:** üst üste 6 soru (yaklaşık iki gün) cevapsız kalırsa gündüz soruları bir hafta susar, akşam sorusu kalır. Ayarlar > Sağlık > Su
   altında anahtarı vardır (başlangıçta açık). Sessiz saatte bildirim sessizdir.
7. **Ajan** `health_water_ask` ile durumu ve saatleri okur, anahtarı açıp kapatır. Saat ya da miktar yazamaz; kullanıcının söylediği suyu
   bugünkü gibi `health_record` ile kaydeder.

## Gizlilik ve sınırlar

- Miktarlar şifreli sağlık veritabanında kalır. Tercih dosyasında yalnız soru saatleri ve sayaçlar vardır; günlüklere miktar yazılmaz.
- Kilit ekranında yalnız "Su" yazar. Ana ekran parçası bugünkü miktarı gösterir (onu kullanıcı koyar).
- Aynı soruya ikinci dokunuş kayıt eklemez. Akşam sorusu ertesi güne kayıt yazmaz. Daha düşük sayı seçmek kayıt silmez.
- Unutulan günler genel miktarı düşük gösterir; akşam tamamlandıkça düzelir.

## Cihazda doğrulama

1. Öğlen soru gelsin, "1 bardak"a bas: bildirim kalkmalı, Sağlık > Bugün'de 250 ml artmalı.
2. Ana ekrana "Su" parçasını ekle, "+1 bardak"a bas: bardak ve sayı uygulama açılmadan değişmeli.
3. 21:15'te eksik günde soruyu aç, bardak seç, kaydet. Sayfayı kaydetmeden kapatınca kayıt eklenmemeli.
4. Telefonu yeniden başlat: soru yine gelmeli.
