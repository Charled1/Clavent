# ADR-0100: Proaktif: hesap telefonda, cümle modelde, tek öneri

Tarih: 2026-12-22 · Durum: kabul edildi · ADR-0045 (sağlık), ADR-0070 (kalp atışı) üzerine · Maket: `docs/design/leap/maketler-2-proaktif.html` (onaylı)

## Bağlam

Kullanıcı: "proaktif rezil zaten ekranda da rezil bunu sen quant seviyesine çıkar." Eski akış neredeyse her gün aynı sanal kazanç kartını
gösteriyor, ayarlar ekranın ortasında duruyordu. Aynı dilimde gün içi uyanma ve Gece Aklı isteniyordu.

## Karar

1. **Hesap modelsizdir** (`:proactive`, `dev.claudephone.signal`). Her alan günde tek sayıya iner:
   - **Normal aralık:** kullanıcının kendi P10–P90'ı, en az 10 gün. Bütün alanlar aynı cetvelde durur. Toplanan bir sayının düşüklüğü gün bitmeden yargılanmaz.
   - **Kalıcı değişim:** son 14 gün, 56 günlük pencerenin öncesiyle; hafta içi ve sonu ayrı karıştırılan permütasyon testi, Benjamini–Hochberg %10.
   - **Bağ:** haftalık ritim çıkarılmış Spearman, aynı gün ve ertesi gün; ardışık günlerin benzerliği için Bartlett etkin gün sayısı.
     Ekran "biri ötekinin nedeni olmayabilir" der.
   - **Ay sonu:** harcama günlerinden yeniden örnekleme ve bilinen ödemeler; 10 denemenin 8'inin düştüğü aralık.
   - **Öncelik:** etki, güven, zaman ve yararın geometrik ortalaması, alanın geçmiş isabetiyle çarpılır. Eşiğin altı gösterilmez.
2. **Tek öneri.** Kullanılan ya da geçilen öneri 14 gün susar ve alanın yararını değiştirir. Öneri kendiliğinden hiçbir şey yapmaz; düğme, sayfada
   açıkça yazan isteği kişisel ajana gönderir ve iş bugünkü politika yolundan geçer.
3. **Tahminler yazılır ve yargılanır.** Verilen aralık sonradan değişmez. İsabeti düşen alandan daha az öneri çıkar.
4. **Uyanma:** saatte bir telefonda bakış. Gece 01–05 arası, şarjda ve ekran kapalıyken bir kez ana model. 08–21 arası, sessiz saat dışında,
   yalnız yeni bir bulgu için hafif model; en az 2 saat arayla, varsayılan 4, en çok 8. "Beklet" açıkken model uyanmaz ve bildirim çıkmaz.
   Hepsi Proaktif'in günlük istek sınırına yazılır.
5. **Model yalnız cümle kurar ve kayıtları birlikte okur.** Aracı yoktur. Verdiği kimlikler ve iki haneli ya da daha uzun sayılar ona verilen
   satırlarda bulunmazsa cevap atılır, hazır cümle kalır.
6. **Bildirim** içerik taşımaz ("Sana bir önerim var"), Proaktif'in günlük bildirim sınırına ve sessiz saatlere uyar.
7. **Ajan** `proactive_look` ile sonucu okur, `proactive_settings` ile uyanma sayılarını değiştirir. Hangi verinin modele gideceğini değiştiremez.
8. Günlük sanal kazanç kartı kalktı; sayısı cetvelde. Eski kartlar da yüklenirken atılır.

## Gizlilik ve sınırlar

- Alan başına üç seçenek: Kapalı, Telefonda, Modelle. Başlangıç: bütçe, takvim ve Vadeli "Modelle"; sağlık, mesaj sayısı ve ekran süresi
  "Telefonda". Önceden kapatılmış kaynak kapalı kalır. Daraltılan alanın sonuçları hemen silinir.
- Sağlık alanının seçimi sohbette de geçer (2026-12-23): "Modelle" değilse `health_query` modele sayı vermez, nedenini ve ayarın yerini söyler.
  Ajanın kendi aletleri ve mini uygulamalar telefonda okumaya devam eder; sağlık okuyabilen bir aletin cevabı ve durma nedeni modele geçmez,
  yalnız ne kaydettiği söylenir. Böylece seçim, Proaktif dışında da aynı anlama gelir.
- "Telefonda" kalan alanın önerisinde kullanıcı düğmeye basarsa isteğin metni (iki ortalama) sohbete, dolayısıyla modele gider; metin önceden görünür.
- Mesajların yalnız sayısı okunur. Bildirim kartları ayrıdır: karar modeli açıksa kısa alıntı eskisi gibi ona gider.
- Sonuçlar `files/proactive/mind.sealed` içinde, sağlık kayıtlarının Android Keystore anahtarıyla şifreli durur. Yedeğe girmez. Günlüğe yalnız sayaç yazılır.
- Android ekran süresini bir hafta kadar saklar; biten günler tek sayı olarak 84 gün tutulur. İlk 10 günde karşılaştırma yapılmaz.
- Kaydedilmemiş harcama, harcanmamış görünür: sonuç kayıtlar kadar doğrudur.

## Cihazda doğrulama

1. Proaktif'i aç, "Şimdi bak"a bas: cetvel dolmalı, 10 günü olmayan alan "n/10 gün" demeli.
2. Ayarlarda Bütçe'yi "Kapalı" yap: harcama satırları ve ay sonu grafiği hemen gitmeli.
3. Gece şarjda bırak: sabah Ayarlar > Proaktif > Bugün, modele danışma sayısını göstermeli.
4. "Geç"e basınca aynı öneri dönmemeli; "Neden?" sayfasındaki istek, düğmeden sonra sohbette aynen görünmeli.
