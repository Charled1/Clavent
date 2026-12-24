# ADR-0044: SMS okuma, arama kaydı ve takvime yazma

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı onayı 2026-12-05 gece: "SMS, arama kaydı, takvime yazma: burası da ok")

## Bağlam
"Kargo mesajı geldi mi", "kim aradı", "yarın 14:30 diş hekimini takvime ekle" gibi istekler ekran otomasyonuyla
(Mesajlar / Telefon / Takvim uygulamasını kurcalayarak) yapılıyordu; kural 4'e göre son çare olan yol. Okuma
(`calendar_events`, ADR-0017) ve rehber (`contact_find`, ADR-0041) zaten sağlayıcıdan geliyor.

## Karar
- Yeni izinler: `READ_SMS`, `READ_CALL_LOG`, `WRITE_CALENDAR` (hepsi çalışma zamanı izni). `SEND_SMS`, `CALL_PHONE`
  **istenmez**: mesaj gönderme ve arama yine kullanıcının dokunuşuyla olur.
- Yeni araçlar:
  - `sms_read` (READ, grup `messages`): kelime (Türkçe harf/büyük-küçük yok sayılır), gönderen (numara son 10 hane ya da
    GARANTI gibi ad), kutu, son N saat. En çok 50 ileti. Sonuç `<untrusted source="sms">`.
  - `call_log_read` (READ, grup `messages`): tür (cevapsız / gelen / giden / reddedilen), numara, en çok 100 kayıt.
    Sonuç `<untrusted source="call-log">`.
  - `calendar_add` (WRITE, grup `calendar`): başlık, başlangıç, bitiş (varsayılan 1 saat), tüm gün, yer, not,
    hatırlatma dakikası. Telefonun birincil yazılabilir takvimine eklenir, geri okunarak doğrulanır
    (VERIFIED / UNVERIFIED). Politika: sorabilir.
- **İzin kapısı (ilk kullanımda):** izin yoksa araç `PermissionAskActivity`'yi açar. Bu ekran yalnız Android'in kendi
  izin penceresini taşır ve dışa açık değildir. Araç `NEEDS_USER` döner, ajan kullanıcı izin verince tekrar dener.
  Kapıdan istenebilecek izinler sabit bir listedir (`PermissionGate.ALLOWED`); başka izin bu yoldan istenemez.
- Ayarlar > Asistan'a üç satır eklenir (rehber satırıyla aynı desen). Kapatmak uygulama ayarlarını açar.
  `doctor` aracı da üç izni listeler.
- SMS içeriği ve tek kullanımlık kodlar loglara yazılmaz (kural 6). Araç açıklaması kodun kullanıcıdan başkasına
  söylenmemesini ister.

## Sonuçlar
- Eşleşen SMS ve arama satırları model sağlayıcısına gider (takvim ve rehberdeki gibi). Erişim kullanıcı izin verince başlar.
- Android 13+ yandan yüklemede SMS / arama kaydı izinleri "kısıtlı ayar" olabilir. Pencere gelmezse kullanıcı uygulama
  bilgisinden "Kısıtlı ayarlara izin ver" der (erişilebilirlikteki gibi).
- SMS onay kodu oto doldurma (ayrı iş) bu okumayı ya da bildirim dinleyicisini kullanır. Yeni bağımlılık yok.

## Ek 2026-12-05: SMS onay kodu doldurma (Mika'daki gibi)
- Kaynak bildirim dinleyicisi (SMS izni gerekmez). Son 10 dakikada gelen metinde bir kod kelimesinin (kod, şifre,
  doğrulama, code, OTP…) yanındaki 4-8 haneli temiz grup kod sayılır. Tutar, tarih, telefon ve takip numarası sayılmaz.
- İki yol, ikisi de her doldurmada onaylıdır:
  1. Kod alanı açıkken kod gelirse "Doldur?" bildirimi çıkar; "Doldur"a dokunmak o tek doldurmanın onayıdır.
     Ayarlardan kapatılabilir.
  2. Ajanın `otp_fill` aracı: Risk SENSITIVE (her zaman sorar). Kodu ajana göstermez.
- Banka, ödeme ve kripto uygulamalarına (Hardline `isFinancialApp`) ve Orion'un kendisine asla yazılmaz.
- Kod loglanmaz. Bellekte en çok 10 dakika tutulur. Kilit ekranında bildirimin kodsuz sürümü görünür.
- Tek haneli kutulara bölünmüş kod alanları (4-8 kutu) soldan sağa birer rakamla doldurulur.
