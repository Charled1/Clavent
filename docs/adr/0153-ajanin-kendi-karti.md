# ADR-0153: Ajan kartını hazır parçalardan kendisi kurar

Durum: kabul · 2027-01-02 · Proje sahibinin kararı ([tasarım](../design/ajan-getirir/README.md))

## Sorun
Her soruya önceden kart çizilemez. Ajan karşılaştırma tablosunu ya da seçimi yalnız yazıyla anlatıyordu.

## Karar
1. **`card_show`.** Ajan 14 parçayı sıraya dizer: başlık, yazı, durum, bilgi, sayı, eski → yeni, liste, tablo, önizleme, ilerleme,
   seçim, giriş, kaynak, düğme. Çizimi, renkleri ve düğme adlarını uygulama verir. HTML, resim ve parola alanı yoktur.
2. **Dokunuş yalnız söz söyler.** "Bunu seç" ve "Evet, yap" kullanıcının mesajı olarak sohbete yazılır ve yazılmış mesajla aynı
   yoldan geçer; onay gereken iş yine sorulur. Kart kendisi hiçbir iş yapmaz. Üçüncü düğme bir bölümü açar.
3. **Sınır uygulamadadır** (`OwnCard.problem`): 8 KiB, 16 parça, 6 satır × 3 sütun, 6 seçenek, 2 giriş, 1 düğme. Hatalı kart
   çizilmez; ajana neyin yanlış olduğu söylenir. Parola, kod ve anahtar soran giriş reddedilir.
4. **Kart sohbetin kaydındadır.** Ayrı bir depo yoktur, sohbet silinince o da gider. Yalnız bu aracın sonucu kart çizer; web ya da
   posta yazısı çizdiremez. Görünmeyen ve yazıyı ters çeviren karakterler reddedilir, kaynağın sitesini uygulama yazar.
5. Yalnız son cevabın kartına dokunulur. Konuşma ilerleyince kart yalnız anlatır.
6. Arka plan işi kart kurmaz, sonucunu yazı olarak verir. Bilinmeyen sürüm tek cümlesiyle görünür.

7. **PC'de de aynı araç, aynı parçalar ve aynı sınırlar** (`pc/app/own_card.blood`). Düğme yalnız cevap verir ya da "evet" der;
   bölüm açan düğme yoktur. Kart yalnız kullanıcının tek ajanla kendi sohbetinde kurulur: yardımcı, bot, yarış, plan ve ekip
   parçası sonucunu yazıyla verir. İşin günlüğünde durur, pencere yeniden açılınca yerindedir.

## Sınırlar
- Seçeneğin yazısını ajan yazar; kullanıcı gördüğünü gönderir. Koruma, işin kendi izin yoludur.
- Parola süzgeci kelimeye bakar, her dolaylı soruyu yakalamaz.
