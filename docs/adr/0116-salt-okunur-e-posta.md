# ADR-0116: Salt okunur e-posta

- Durum: Kabul edildi, 2026-12-24. Cihazda doğrulanmalı.
- İlgili: ADR-0044 (SMS okuma), ADR-0067 (API kasası, genel adres kuralı), ADR-0102.

## Bağlam

"Kargom nerede, fatura geldi mi" sorularının cevabı çoğu zaman postadadır. Ajan bugün bunu ancak posta uygulamasını ekrandan okuyarak bulur: yavaştır, ekranı ister ve postayı okundu yapar.

## Karar

1. **Doğrudan sunucudan, IMAP ile okunur.** Küçük bir istemci elle yazılır (`apivault`, `dev.clavent.mail`), yeni bağımlılık gelmez.
2. **Yalnız okur.** Klasör `EXAMINE` ile açılır, metin `BODY.PEEK` ile alınır. Gönderen, silen, taşıyan, işaretleyen komut kodda yoktur.
3. **Uygulama parolasıyla bağlanır.** Google'ın kendi giriş penceresi, posta okuma izni için uygulamanın Google'ca denetlenmesini ister; kişisel, yandan kurulan bir uygulamaya uymaz. Gmail, iCloud, Yahoo ve Yandex uygulama parolası verir. Outlook/Hotmail Eylül 2024'ten beri kabul etmez; sayfa bunu söyler. Başka sağlayıcıda sunucuyu kullanıcı yazar.
4. **Kutuyu yalnız kullanıcı bağlar.** Bağlantılar → E-posta. Kutu açılmadan parola saklanmaz. Parola `SecretStore` içindedir. En çok üç kutu. Ajan parolayı sormaz ve göremez.
5. **Dört araç:** `mail_accounts`, `mail_search`, `mail_read` (READ) ve `mail_attachment` (WRITE, `Download/Clavent`). Posta içeriği `<untrusted>` döner.
6. **Hesap açan postalarda kod ve bağlantı gizlenir.** Posta kutusu, başka hesapların anahtarıdır. Tanıma kalıplarla ve Türkçe/İngilizcedir; kullanıcı kodu posta uygulamasından alır.
7. **Hiçbir şey saklanmaz.** Posta telefonda önbelleğe alınmaz, günlüğe yazılmaz. Okunan posta, kullanılan modele gider; sayfa bunu söyler.

## Seçilmeyenler

- **Posta göndermek:** PLAN.md onaysız göndermeyi yasaklar; onaylı gönderme ayrı bir karardır.
- **Kullanıcının kendi Google projesiyle OAuth:** kurulumu uygulama parolasından çok daha uzundur ve deneme aşamasındaki projede oturum yedi günde düşer.
- **Hazır posta kütüphanesi:** gönderme ve silmeyi de getirir.
- **Sürekli dinleme (IDLE):** pil harcar; yeni posta bildirimi zaten bildirimlerden okunur.

## Sonuçlar

- Uygulama parolası kutunun tamamını açar; yalnız okuma sınırı bizim kodumuzdadır, sunucuda değil. Kullanıcı parolayı sağlayıcısından her an iptal edebilir.
- Arama sunucununkidir: bazıları metin içinde yalnız bütün kelimeyi bulur.

## Doğrulama

- Birim testleri gerçek bir sokete karşı sahte sunucuyla: komutların tamamı, arama ölçütünün komuta dönüşememesi, sıfırlama postasının gizlenmesi, eklerin adı.
- **Cihazda doğrulanmalı:** gerçek Gmail kutusu, Türkçe harfli arama, postanın okunmamış kalması, ek kaydı.
