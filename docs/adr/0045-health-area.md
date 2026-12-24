# ADR-0045: Sağlık alanı — ölçümler, dosya, ilaç ve takviye

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı kararları 2026-12-05; maketler `reports/saglik-maket.html`,
`reports/saglik-maket-2.html`, "tasarım ok")

## Bağlam
Kullanıcı sağlığını Orion'da tutmak istiyor: saatten her gün gelen tansiyon, nabız ve oksijen (FitCloud), uyku, adım,
boy/kilo, su, elle girilen şeker; kan tahlilleri, kullanılan ilaç ve takviyeler, röntgen ve diğer raporlar, şikâyetler,
doktora iletilecek notlar; Stres ve Zihin Odası. Herkesin ölçtüğü şey farklıdır (şeker ölçmeyen, tansiyon istemeyen
olabilir) ve saat uygulaması da farklıdır. Sağlık verisi en hassas veridir.

Önceki deneme (`ad6ba6d`, yalnız `backup/futuristic_orion-2026-12-04` dalında) şifreli tek JSON belge ve Health Connect
kullanıyordu. Birleştirilmedi; bu ADR onun yerine geçer.

## Karar
- **Ayrı veritabanı** `health.db` (Room, `HealthDatabase`; sürüm 1 ölçümler, sürüm 2 `med`, `dose_log`, `entry`, `lab_result`, `lab_draft` — `MIGRATION_1_2` ve testiyle). Bütçe ve hafıza veritabanlarına karışmaz.
  Şema değişikliği = migration + migration testi (kural 10).
- **Alan şifreleme:** tür, zaman, birim ve kaynak düz (sorgu ve sıralama için); değerler, notlar, rapor metni, tahlil
  değerleri ve ilaç adı `FieldCipher` ile Android Keystore anahtarı (`claudephone_health`, AES-GCM) üzerinden şifrelenir.
  Yeni bağımlılık yok. Anahtar cihazda kalır; cihaz yedeğiyle taşınmaz.
- **Ölçümler** (`measurement` tablosu): tansiyon (sistolik/diyastolik), nabız, SpO₂, şeker, kilo, boy, su, adım, uyku
  (dakika + kalite). Aralık doğrulaması saf kodda (`HealthParse`). Aynı tür + aynı dakika + aynı kaynak yeni
  satır açmaz, günceller (sabah görevi iki kez çalışsa da tek kayıt).
- **Parametrik ölçümler (kullanıcı kararı):** Ayarlar > Sağlık'ta her ölçüm için iki anahtar:
  "Takip et" (kapalıysa ekranda ve Orion'da yok sayılır; kayıt reddedilir) ve "Orion sormadan kaydetsin"
  (kapalıysa `health_record` her kayıtta onay ister). Varsayılan: hepsi takipte, hepsi sormadan.
- **Kaynak:** Orion yönetir. Saat uygulamasının (kullanıcıda FitCloud) ekranını okuyup `health_record` ile yazar; kayıtta
  kaynak saklanır. Ekran otomasyonu kural 4'te son çaredir; FitCloud'un başka kapısı olmadığı için bilerek seçildi.
  Health Connect ayrı bir ADR ile sonra eklenebilir (targetSdk 28 ile izin akışı doğrulanmadı).
- **Araçlar** (grup `health`): `health_record` (WRITE; takip dışı tür reddedilir, "sormadan" kapalıysa onay),
  `health_query` (READ; son değerler, ortalama, en yüksek/düşük; sonuç `<untrusted source="health">`). Sonraki
  dilimler: ilaç ve takviye (`health_med`, hatırlatma bildirimi "Aldım / 30 dk / Atla", kilit ekranında ad gizli),
  tahlil (`health_lab_add`: OCR → onay tablosu → yalnız onayla kayıt), rapor, şikâyet, doktor notu, doktor özeti
  (Android `PdfDocument`, paylaşım penceresi), Zihin (stres elle), eşik uyarıları (eşikler kullanıcıda, varsayılan yok),
  hedef önerisi (Orion kiloya göre önerir; kullanıcı kabul etmeden değişmez).
- **Dilim 2–5 (2026-12-05) araçları:** `health_med_add/list/end/log` (WRITE/READ), `health_med_delete` (SENSITIVE, her zaman sorar);
  `health_note_add`, `health_stress`, `health_note_end` (WRITE), `health_notes` (READ), `health_note_delete` (SENSITIVE);
  `health_lab_draft` (WRITE: yalnız taslak; sohbet eki ya da /sdcard yolu, görüntü ya da PDF (ilk 5 sayfa, PdfRenderer); OCR birim hataları (mgldl → mg/dL) düzeltilir; değer kullanıcı Dosya › Tahliller'de onaylayınca sonuç olur), `health_labs` (READ);
  `health_goal_propose` (WRITE: yalnız öneri; Bugün'de "Kabul et / Değiştir"). Su = kilo × 35 ml (250 ml'ye aşağı),
  adım = 14 günlük ortalama + 500 (500'e yukarı), uyku = 7 sa; yaşam tarzı hedefi, tıbbi değil.
- **Hatırlatma ve uyarı:** kanal `health`; tek tam zamanlı alarm (`MedReminderReceiver`, exported=false) sıradaki doz,
  erteleme bitişi ya da 2 saatlik cevapsız sınırında uyanır. Kilit ekranında yalnız "İlaç zamanı" / "Sağlık uyarısı".
  Eşik uyarısı (`AlertingHealthRepo`) yalnız kullanıcının Ayarlar > Sağlık'ta girdiği alt/üst sınırla çalışır; tansiyonda
  büyük değere bakar; aynı dakikada yeniden kaydedilen ölçüm yalnız öncekinin geçmediği bir sınırı geçerse uyarır.
  Yeni izin `RECEIVE_BOOT_COMPLETED` (normal izin, 2026-12-05): yeniden başlatma ve güncelleme alarmı sildiği için
  `MedReminderReceiver` `BOOT_COMPLETED` ve `MY_PACKAGE_REPLACED` alır ve alarmı uygulama açılmadan yeniden kurar;
  alıcı exported=false kalır (yalnız sistem yayını ve uygulamanın kendi PendingIntent'leri ulaşır).
- **Doktor özeti:** son 3 ay; `cache/health/` altına tek PDF (FileProvider yalnız `camera/` ve `health/` paylaşır),
  her üretimde eskisi silinir; paylaşım penceresini kullanıcı açar.
- **Sınırlar:** tıbbi yorum ve tavsiye yok; Orion yalnız sayı, aralık ve eğilim söyler. Değerler loglara yazılmaz
  (kural 6). Silme ve düzeltme her zaman sorar. Doktor özeti yalnız kullanıcı paylaşınca cihazdan çıkar.

## Sonuçlar
- Orion'un `health_query` ile sorguladığı değerler, yalnız sağlık alanı "Modelle" iken model sağlayıcısına gider (ADR-0100, 2026-12-23);
  takip dışı türler hiç gitmez.
- Günün sayısı tek yerde hesaplanır (`HealthDay`): su toplanır; adım günün en büyüğüdür, çünkü saat gün içi toplamı yeniden yazar; uyku en uzun
  kayıttır, öğleden sonra yazılmış ve gecenin yarısını (en çok 3 saat) aşmayan en uzun kayıt gündüz uykusu olarak eklenir.
- Ekran: tek alan, sekmeler Bugün · Akış · Dosya · Zihin; giriş çekmecedeki Sağlık karosundan ve ana sayfa cümlesindeki
  bugünkü tansiyondan. Dört sekme de dolu (2026-12-05): Bugün'de sıradaki doz ve hedef önerileri, Dosya'da klasörler ve "Doktora götür",
  Zihin'de stres 1–10 + tetikleyici ve 4-4-6 nefes. Bugün ve Akış'ın altında hızlı yazma çubuğu: "şeker 104", "2 bardak su",
  "D3'ü aldım" telefonda kaydedilir, gerisi sohbette Orion'a gider. Karoya dokununca son 7 gün ve elle kayıt açılır (kullanıcının kendi kaydı, onay istemez);
  su karosu her dokunuşta 250 ml ekler.
- Sabah görevi (kullanıcının 09:00 görevi) `health_record` kullanacak şekilde ve uykuyu da okuyacak şekilde Orion
  tarafından güncellenir (`task_update`, onaylı).
