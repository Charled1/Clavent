# ADR-0142: PC botları

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 10, adım 10 ve 11.

## Karar
1. Bot, öteki işlerle aynı yoldan çalışır: kullanıcının kurulu ajan programı, kendi hesabıyla. Kendi motorumuzu beklemez. Telefonun Blood motoru (`native/beyin`) Windows'ta olduğu gibi geçiyor
   (50 test), ama PC ona bugün bağlı değil. PC Blood olduğu için (ADR-0137) 10. adımdaki Kotlin modülü bölme işi yapılmaz; telefon kodu değişmez.
2. Ne zaman: elle, gün ve saatte, birkaç saatte bir, klasöre dosya gelince, bir iş bitince. Cümleyi forma bir model değil kod çevirir.
3. Saat, başlamadan önce yazılır ve duvar saatiyle tutulur; saat geri alınınca ya da dilimi değişince iş yinelenmez. Aynı anda açık iki pencereden yalnız birincisi bot çalıştırır (dosya kilidi).
4. Clavent kapalıyken ya da bilgisayar uyurken kaçan iş kendiliğinden başlamaz. Açılışta söylenir, kullanıcı "Şimdi yap" ya da "Geç" der. On dakikaya kadar gecikme kaçırma sayılmaz.
5. İki izin var, ikisi de kapalı başlar: kendi klasörüne dosya yazma ve gerisi için kart çıkarma. Kapalı olan, sormadan reddedilir. Yarım saat cevaplanmayan kart hayır sayılır.
6. Hafıza botun son sözünün `MEMORY:` altındaki kısmıdır; Clavent `botlar\<id>\hafiza.md` dosyasına yazar ve bir sonraki işe kendisi koyar. İçinde anahtar varsa saklanmaz. Öteki botun hafızası verilmez.
7. Dosya ya da iş bitmesiyle uyanan bot günde en çok 24 kez çalışır, kendi yazdığıyla uyanmaz. Dolar sınırı konmadı: programlar plandan çalışırken tutar bildirmiyor.
8. Kopyada ad, iş ve saat gider. Hafıza, klasör, izinler ve kişisel bilgi gitmez; gelen bot duraklatılmış ve izinleri kapalı açılır, kaydetmeden önce gösterilir.

## Sonuçlar
- Programın kendi ayarında önceden izin verilmiş bir komut karta uğramaz. Bot sayfası "izin isteyen her şey kapalı" der, "hiçbir komut çalışmaz" demez.
- Pencere kapalıyken bot çalışmaz; arka plan servisi kurulmaz.
