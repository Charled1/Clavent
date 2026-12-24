# Saat (Clock) — kullanım notları

Ajanın tanıdık uygulamalarda daha az yanlış yol denemesi için genel bilgiler.
Kişisel veri içermez; gerçek alarm/kayıt burada yazılmaz.

## Genel yapı
- Sekmeler: **Alarm, Dünya saati, Kronometre, Zamanlayıcı** (sıraları ve adları sürüme göre değişebilir).
- Hangi sekmede olduğunu ekran araçlarıyla (`screen_read`) doğrula; işlem sekmeye göre değişir.

## Alarmları sayma veya listeleme
- Liste ekrana sığmayabilir ve aynı saatte birden çok alarm olabilir. Kaydırıp sayma: `screen_do` içinde
  son adım olarak `collect` kullan, bütün satırları açık/kapalı durumuyla bir kez verir.

## Alarm ekleme
1. Alarm sekmesindeyken **sağ alttaki `+` (artı) simgesine** dokun.
2. Açılan tekerleklerle **saat ve dakikayı** seç; AM/PM varsa onu da ayarla.
3. **Etiket alanı** görünürse buraya bir ad yaz. Bazı sürümlerde bu adım kaydettikten sonraya kalır:
   alarm listede görününce yanındaki **"Etiket ekle"** bağlantısıyla etiket sonradan da yazılabilir.
4. **Kaydet** (bazı sürümlerde `+` yeniden Kaydet'e dönüşür) ile alarm tamamlanır.
5. Listede alarm satırının açık/kapalı durumunu anahtarla kontrol et; kapalıysa çalışmaz.

## Zamanlayıcı (Timer)
1. Zamanlayıcı sekmesine geç.
2. Saat/dakika/saniye tekerlekleriyle **süreyi gir** (veya hazır sürelerden birini seç).
3. **Başlat** tuşuna dokun; geri sayım başlar, durdur/sıfırla tuşları belirir.

## Alarm silme
- Silinecek **alarma dokun** (satırı aç/ayrıntıya gir).
- Açılan ekranda büyük **"Sil"** düğmesine dokun.
- Cihaz **onay isteği** çıkarır; onaylayınca kayıt kalkar. (Zamanlayıcı için de benzer akış geçerlidir.)

## Dikkat edilecekler
- Silme ve değiştirme yaparken yalnızca görevin kendisinin oluşturduğu kayıtlarla işlem yap; kullanıcının mevcut alarmlarına dokunma.
- Saat/dakika seçerken 12/24 saat biçimini ve AM/PM'i karıştırma; yanlış saat kurulur.
- Ekran araçlarıyla element id kullanmak, koordinata dokunmaktan daha güvenilirdir.
