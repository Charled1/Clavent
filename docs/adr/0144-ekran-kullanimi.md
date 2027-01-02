# ADR-0144: PC'de ekran kullanımı Blood ile yazıldı

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) adım 18, [ADR-0136](0136-pc-kullanimi-ve-karar-modeli.md) ve [ADR-0137](0137-pc-blood.md) üzerine.

## Karar
1. Windows'un erişilebilirlik arayüzü (UI Automation) Blood'dan doğrudan çağrılır: `pc/screen`. C#, .NET, JNA ya da başka kitaplık yok.
2. Dört araç vardır: `screen_windows`, `screen_read`, `screen_act`, `screen_picture`. Ajanın araç sunucusu yalnız isteği yazar; okuyan ve dokunan tek yer penceredeki `screen_hand`'dir. Böylece izin, sıra ve durdurma bir yerdedir.
3. Her adımdan önce pencere yeniden okunur. Hedef yoksa ya da birden çoksa dokunulmaz. Fareyle dokunmadan önce o noktada gerçekten o pencerenin olduğuna bakılır.
4. Önce Windows'un kendi yolu (bas, işaretle, seç) kullanılır. Liste satırları, açılır listeler ve büyük yazı alanları fare ve klavyeyle yapılır, çünkü dışarıdan değiştirilince bazı programlar bunu duymuyor ve eski değeri kaydediyor (denemede çıktı).
5. İzin programa ve işe verilir. Gönder, sil, satın al, kur gibi adlar, yazı alanı dışında Enter ve Sil tuşu, koordinata dokunma ve Dosya Gezgini'ndeki her adım ayrıca sorulur.
6. Hiç açılmayanlar: Clavent'in kendisi, terminaller ve sistem araçları (oradan yazılan komut, komut iznini atlatırdı), parola yöneticileri, banka ve para pencereleri, UAC, yönetici olarak çalışan programlar. Parola alanının içeriği Windows'tan hiç istenmez; alan pencerede duruyorsa resim de alınmaz.
7. Kullanıcının panosuna dokunan tuşlar (kes, kopyala, yapıştır) ve Windows tuşu ajana kapalıdır.
8. Kullanıcının dokunduğu, son girişin zamanından anlaşılır. Clavent'in kendi penceresindeki dokunuş sayılmaz. Devralınca kalan adımlar "Sürdür" ile kaldığı yerden sürer.
9. Karar modeli, adresle eklenen modellerden seçilir (adım 12) ve varsayılan kapalıdır. Yalnız iki soruda kullanılır: büyük pencerede işe yarayan öğeler, tarif edilen düğme. Cevabından yalnız numaralar okunur.

## ADR-0136'dan ayrılan yerler
- `:decision` JVM modülüne bölünmedi; PC Blood olduğu için o kod paylaşılamaz. Telefon kodu değişmedi.
- System One biçimi (TypeSafe) PC'de yok, yalnız OpenAI biçimi var. Sayfanın durumu, kayıtlı yollar ve "bu iş hangi ajana uyar" soruları karar modeline bağlanmadı.

## Sonuçlar
- Yasak pencereler ada göre tanınır; adını saklayan bir program bu ağdan geçer. Asıl koruma programa verilen izindir.
- Kendi dokunuşumuzla aynı anda gelen kullanıcı dokunuşu kaçabilir, sonraki harekette durur.
- Erişilebilirlik bilgisi vermeyen programda (oyunlar, bazı çizim programları) yalnız resim ve koordinat kalır.

## Ölçüm sonrası (2 Ocak 2027)
- Karar modeli ana modele giden yazıyı %10 azalttı, ama yerel 4B modelle 20 işin süresi 218 saniyeden 279 saniyeye çıktı. Hızlandırdığı iddia edilmez; kapalı başlar.
- Codex, MCP sunucusunun yönergesini okumadığı için açık pencereyi kendi komut satırıyla sürmeye kalktı. Ona aynı cümle `developerInstructions` ile verilir.
- Kendi dokunuşumuzdan sonra "son girdi" zamanını üstlenmek, kullanıcının o sırada oynattığı fareyi gizliyordu. Farenin yeri de tutulur; bizim koymadığımız yerdeyse kullanıcıdır. Bekleme adımında hiçbir girdi üstlenilmez.
- Aynı programın birkaç penceresi tek kartla sorulur.
