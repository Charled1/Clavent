# ADR-0154: Sohbette eski → yeni kartı ve PC'de ayar defteri

Durum: kabul · 2027-01-02 · [Tasarım](../design/ajan-getirir/README.md), telefondaki karşılığı [ADR-0131](0131-ajanlarin-ayar-defteri.md)

## Sorun
PC'de ajan hiçbir ayarı değiştiremiyordu; telefonda değişikliği yalnız yazıyla söylüyordu.

## Karar
1. **PC'de sekiz ayar ajana açıktır** (`pc/app/book.blood`): dil, yeni işe başlayan ajan, önce plan, bildirim, uyanık tutma,
   pencere kapanınca çalışma, Windows ile başlama, biten işlerin süresi. Listede olmayan ayar kapalıdır: onay, izinler,
   ekran, karar modeli, araçlar, anahtarlar, telefon, hesaplar.
2. **Ajan değiştirince sohbette kart çıkar:** eski, yeni, neden; "Geri al" ve "Böyle kalsın".
3. **Kendiliğinden daha çok çalıştıran değişiklik sorulur** (uyanık tutma, arka plan, Windows ile başlama). Tam onay bunu
   yanıtlar, çünkü kullanıcı yalnız ödemede sorulmasını seçti ve değişiklik geri alınır.
4. **Silen değişiklik ajana kapalıdır.** Biten işlerin süresini kısaltmak işleri kalıcı siler, geri al onları getiremez.
5. **"Böyle kalsın" kilittir.** Kilidi yalnız kullanıcı açar: kartta ya da Ayarlar'da. "Kullanıcı istedi" sözü aşmaz.
6. Geri alınan değer 14 gün yeniden denenmez, kullanıcı istemedikçe. Değer o arada değiştiyse geri alma üstüne yazmaz.
7. Yalnız kullanıcının tek ajanla kendi sohbetinde çalışır; bot, yardımcı, plan ve ekip parçası ayar değiştiremez.

8. **Telefonda da aynı kart çıkar.** Araç sonucu yalnız değişikliğin kimliğini taşır; kart eski, yeni ve nedeni defterden okur,
   modelin yazısından değil. Tema, üslup, sesli okuma ve susunca gönderme de deftere girdi: ajan bunları yalnız kullanıcı
   isteyince değiştirir (`SettingReach.ASKED`).

## Sınır
"Kullanıcı istedi" bilgisini ajan verir. Bu yüzden yalnız 14 günlük beklemeyi aşar; kilidi, silmeyi ve kapalı ayarları aşmaz.
