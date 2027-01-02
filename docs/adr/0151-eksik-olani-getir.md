# ADR-0151: Eksik olan işi bitirmez, bekletir

Tarih: 2027-01-02 · Durum: kabul edildi. Tasarım: [docs/design/ajan-getirir](../design/ajan-getirir/README.md).

## Bağlam
FFmpeg yokken video ekibi birleştirme parçasını işe hiç almıyor, video sessizce filmsiz bitiyordu. Kurunca da işi elle yeniden
yaptırmak gerekiyordu. Proje sahibi: eksik olanı ajan söylesin, kursun, iş sürsün; tam onayda ücretsiz olan sorulmadan kurulsun.

## Karar
1. Eksik parça işin kaydına `needs` satırıyla yazılır. O parça süresiz bekler, öbür parçalar sürer.
2. Kart sohbettedir: ne var, ne eksik, "Kur ve bitir", "Sahneleri ayrı ver". Geri sayım yoktur.
3. Program gelince yalnız onu bekleyen parça başlar, bir kez. Clavent arada kapandıysa açılışta bulur ve aynı yerden sürer;
   ikinci pencere karışmaz.
4. Tam onayda kurulum sorulmaz. Kullanıcının bu sözü winget'in paket ve kaynak koşullarını kabul etmeyi de kapsar.
   Kurulum bir kez denenir; olmazsa kart kalır ve karar kullanıcınındır.
5. "Hepsini durdur" bekleyeni de bırakır: sonradan gelen program iş başlatmaz.

## Sonuçlar
- Şimdilik yalnız FFmpeg bu yoldan gider. Google anahtarı, ses dili ve giriş aynı kayda bağlanacak.
- Ajanın kendi kurduğu kart bu adımda yok; kartı uygulama çizer.
