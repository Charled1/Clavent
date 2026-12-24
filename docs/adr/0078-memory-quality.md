# ADR-0078: Hafızada çelişki, unutma ve kişiselleştirme

Durum: Kabul (2026-12-19). ADR-0024'ün depolama ve gizlilik kuralları geçerli; öğrenen hafızanın davranışını tanımlar.

## Bağlam
Öğrenen hafıza çelişen bir bilgiyi görünce eskisini tazeleyip yenisini atıyordu ("8'de" → "9'da"), dört turun üçünü hiç
okumuyordu, hatırlanan kayıtları kullanıcının sözü sanıyordu, unutulanı yeniden öğreniyordu ve Türkçe ekli kelimeleri
eşleştirmiyordu. "Otomatik öğren" kapatılınca kayıtlı bilgiler de kullanılmıyordu.

## Karar
- **Çelişki:** Çıkarım istemi kayıtlı bilgileri numaralı listeyle görür; model güncellediği/çeliştiği kaydın numarasını
  (`replaces`) döndürür. Yeni söz kazanır, eski metin `previous` alanında kalır ve "Geri al" ile döner.
  "Sormadan kaydet" açık olsa bile kullanıcının kendi yazdığı kayıt ve tek kelimesi farklı "ikiz" cümle sorulur:
  Güncelle / İkisi de doğru / Yoksay.
- **Araç:** `memory_save` benzer kayıt varsa kaydetmez, kaydı döndürür; model `id` ile günceller veya `createNew` der.
- **Unutma:** Silinen ve yoksayılan bilgi 180 gün otomatik öğrenilmez. Cümle saklanmaz; yalnız kelime köklerinin tek yönlü
  kısa özetleri aynı şifreli depoda durur (en çok 100). Kullanıcı kendisi kaydederse engel kalkar; "Tüm hafızayı sil"
  bunları da siler. Süreli bilgi (`until` → `expiresAt`) son gününden sonra kullanılmaz. Hiçbir kayıt kendiliğinden
  silinmez: süresi dolan ve 90 gün kullanılmayanlar tek kartta gözden geçirilir.
- **Kişiselleştirme:** Nasıl yanıt istendiğini anlatan kayıtlar (en çok 2) her mesajla gider; kullanıcı "Her sohbette"
  seçimiyle değiştirir. Diğerleri konuya göre seçilir (Türkçe ekler, dolgu kelimeler ve nadir kelime ağırlığı).
  Hatırlama satırı tarihini taşır.
- **Kullanma ve öğrenme ayrı:** "Kayıtlı bilgileri kullan" yeni anahtardır; ilk değeri eski davranıştır.
- **Öğrenme:** Dört nitelikli turda bir model çağrısı sürer, ama aradaki bütün turları okur; açık değişiklik ("artık…",
  "unutma…") beklemez. Bilgi kullanıcının dilinde yazılır.
- **Uzak gömme:** Kayıt vektörleri yalnız RAM'de tutulur; değişmeyen kayıt sağlayıcıya yeniden gönderilmez. Zayıf benzerlik
  elenir.

## Sonuçlar
+ Yeni alanlar varsayılanlıdır: eski şifreli JSON ve eski sohbet bildirimleri okunur, Room şeması değişmez.
− Kısa özetler sözlükle tahmin edilebilir; güvenlikleri Keystore şifrelemesindendir.
− Çelişki tespiti modelin işaretine dayanır; işaretlenmeyen farklı cümleler yan yana kalır, tarih hangisinin yeni
  olduğunu gösterir.
