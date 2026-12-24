# ADR-0042: Ekran kilidini açma ve uygulama parolaları kasası

Tarih: 2026-11-29 · Durum: kabul edildi

## Bağlam
Orion kilitli asıl ekranda çalışması gereken bir adımda `NeedsUser("The phone is locked…")` ile durur; parola isteyen
bir uygulamada da kullanıcıyı bekler. Kullanıcı otonom devam istiyor: ekranı uyandırıp kilidi açsın, kayıtlı uygulama
parolasını kendisi girsin. Arka plan ekranı (ADR-0012) kilitliyken çalışır; bu karar yalnız asıl ekran içindir.
Tasarım: [screen-unlock-vault-design](../superpowers/specs/2026-11-29-screen-unlock-vault-design.md).

## Karar
- **Saklama:** cihaz PIN'i ve uygulama parolaları `SecretStore`'da (AndroidKeyStore AES-GCM, ADR-0024), anahtar adları
  `device_unlock_pin`, `app_pw:<paket>`. Değerler UI'da geri gösterilmez; log/iz/audit/ToolResult/hafıza/kayıtlı yola girmez.
- **Kilit açmayı model tetikleyemez.** `PolicyEngine` kurucusuna isteğe bağlı `unlocker` eklenir (arayüz değişikliği bu
  ADR ile): `needsUnlock && isLocked()` dalında, ayar açık + PIN kayıtlı + canlı sohbet turu/görev ise kilit açılır; değilse bugünkü `NeedsUser`.
- **Katmanlar:** uyandırma `PowerManager` wake lock; PIN ekranına geçiş Shizuku `wm dismiss-keyguard`,
  olmazsa erişilebilirlik ile bir kaydırma (bkz. 2026-11-29 eki); PIN yazımı yalnız
  erişilebilirlik (SET_TEXT ya da rakam tuşları; `input text` HyperOS logcat'ine düştüğü için kaldırıldı, bkz. son ek).
  Sonuç `isKeyguardLocked` ile doğrulanır. PIN yazılıp kilit açılmazsa tekrar deneme yok; özellik kapanır, kullanıcı bilgilendirilir
  (PIN hiç yazılamadıysa yalnız `NeedsUser`).
- **Yeniden kilit:** Orion açtıysa, tur/görev bitince (5 sn boşluk) son 30 sn'de kullanıcı etkinliği yoksa
  `GLOBAL_ACTION_LOCK_SCREEN` (yoksa Shizuku uyku tuşu).
- **Kasa aracı `password_fill`:** `ScreenTool`, Risk WRITE. Uygulama argümanı yok: parola ön plandaki paketin kaydından
  gelir. Hedef düğüm `isPassword`, paketi ön plan paketiyle aynı, WebView içinde değil olmalı. Yazar, geri okumaz; sonuç
  metni parola hakkında bilgi taşımaz. Kayıtlı yollar bu adımı kaydetmez.
- **Hardline:** `isVaultBlocked` = finans (muafiyet geçerli) ∪ parola yöneticileri ∪ tarayıcılar; kasaya eklenemez,
  araç yazmaz. Parola yöneticisi listesi `DecisionRules`'tan Hardline'a taşınır.
- **Audit:** `screen_unlock`, `screen_relock`, `password_fill` satırları; yalnız paket, yöntem ve sonuç.
- Yeni bağımlılık yok, yeni izin yok (`WAKE_LOCK` var), Room değişikliği yok.

## Sonuçlar
- Kullanıcı cihaz PIN'ini uygulamaya emanet eder: uygulama süreci ele geçirilirse PIN de ele geçer. Bu, kullanıcının
  açıkça istediği ve varsayılan kapalı bir takastır.
- Kilit olayı başına en çok bir yanlış deneme: Android'in deneme sınırına yaklaşılmaz; eskimiş PIN özelliği kapatır.
- Girişi WebView'da yapan uygulamalarda ve tarayıcılarda otomatik parola yok.
- Yeniden başlatma sonrası ilk kilit her zaman kullanıcıdadır.

## Ek (2026-11-29): şifre alanı olarak işaretlenmemiş alanlar
Bazı uygulamalar parola kutusunu `isPassword` olarak işaretlemiyor; `password_fill` orada hiç yazamıyordu.
- Gerçek parola alanı yoksa hedef, odaktaki düzenlenebilir alandır (veya `node`). Paket, WebView ve Hardline kuralları aynen geçerli.
- Böyle bir alana yazmadan önce kullanıcıya uygulama ve alan adıyla sorulur. Kart `TaskCalls.UserOnly` ile istenir:
  tam onay, otomatik mod ve görev izin listesi bu kartı cevaplayamaz (`ApprovalCenter.mustAsk`).
- İzin verilen alan `app_pw_field:<paket>|<görünüm kimliği>` adıyla SecretStore'da hatırlanır; sonraki dolumlar sormaz.
  Kimliği olmayan alan hiç hatırlanmaz. Ayarlar → Güvenlik → Uygulama şifreleri'nde listelenir ve tek tek unutulur;
  uygulamanın parolası silinince alanları da silinir.
- Audit: izin, ret ve hatırlama ayrı satır. Parola yine modele, loglara veya sonuç metnine girmez.

## Ek (2026-11-29): PIN ekranına geçiş `wm dismiss-keyguard` ile
Telefonda (HyperOS, release `18bc3ac`) kilit açılmadı, durum "no_bouncer". Logcat: `requestDismissKeyguard` PIN ekranını
açtı (19:03:00.117), ama show-when-locked `UnlockActivity` çizilince kilit ekranı "occluded" oldu ve PIN ekranı yarım saniye
sonra kapandı (PRIMARY_BOUNCER → OCCLUDED). Karar:
- `UnlockActivity` kaldırıldı. Uyandırma yalnız wake lock (`ACQUIRE_CAUSES_WAKEUP`, telefonda çalıştığı görüldü).
- PIN ekranı: Shizuku hazırsa `wm dismiss-keyguard` (aynı `dismissWithAction` yolu, üstte bizim penceremiz yok); değilse
  erişilebilirlikle bir kaydırma. İlk istek PIN ekranını getirmezse kaydırma bir kez denenir.
- Katman sırası sapması: bu adımda sistem API'si kendi penceresi yüzünden HyperOS'ta çalışmadığı için Shizuku önce gelir.

## Ek (2026-11-29): PIN Shizuku ile değil, yalnız erişilebilirlikle yazılır
Telefonda (release `a0f8686`) durum "wrong_pin" oldu. Logcat: Orion'un 19:47 denemesinde yazılan PIN, cihazın PIN'iyle
aynı uzunlukta değildi (`checkCredential response is ERROR`); 19:50'de yeniden kaydedilen PIN ile kilit açıldı. Yani kod
doğru çalıştı, kayıtlı PIN eskiydi ve özellik kendini kapattı. Ama aynı log bir sızıntı gösterdi: HyperOS, enjekte edilen
her tuş olayını tuş koduyla yazıyor (`MiuiInputKeyEventLog`), dolayısıyla `input text` PIN'i sistem logcat'ine düşürüyordu.
Bu, "loglara sır yazılmaz" kuralını ihlal eder. Karar:
- PIN yalnız erişilebilirlikle girilir (SET_TEXT ya da rakam tuşlarına ACTION_CLICK; olmazsa dokunma hareketi; HyperOS
  dokunma olaylarını koordinatsız loglar). Shizuku yalnız `wm dismiss-keyguard` için kullanılır; PIN hiçbir kabuk komutuna girmez.
- Erişilebilirlik servisi kapalıysa PIN yazılmaz: `no_input`, özellik açık kalır, kullanıcıya sorulur.
- Kullanıcının "önce Shizuku `input text`" seçimi bu nedenle geri alındı.

## Ek (2026-12-01): PIN pad'de tuşlar, yalnız gerçek metin alanında SET_TEXT; hata tanılaması
`80516dc`'den sonra kilit açma telefonda yine başarısız. En güçlü aday (bu telefonda henüz kanıtlanmadı): HyperOS'un
`pinEntry`'si `com.android.keyguard.PasswordTextView`, `editable=true`, `password=true` (Mika issue 881, başka bir Xiaomi
cihazda); EditText olmadığı için SET_TEXT'i kabul etmesi beklenmez, kod ise tuşlara hiç geçmiyordu.
- 0-9 tam tuş takımı varsa tuşlara basılır ("2 ABC" etiketi de tuştur); SET_TEXT yalnız tuş takımsız gerçek metin alanında.
- Son rakamdan sonra 250 ms beklenir; telefon kendisi onayladıysa Enter'a basılmaz.
- Başarısızlıkta audit ve Ayarlar durum satırı adımları ve kilit ekranının teknik özelliklerini yazar (düğüm/rakam sayısı,
  alan sınıfı ve kimliği, plan). Ekran metni, PIN ve PIN uzunluğu yazılmaz.
- Mika kıyası: `wm dismiss-keyguard`, gerekirse bir kaydırma; PIN'i shell yardımcı sürecinden yalnız SystemUI uid'ine
  hedefli KeyEvent ile yazar. HyperOS enjekte tuş kodlarını logladığından bu yol burada seçilmedi.
- Düzeltme: önceki ekteki "kayıtlı PIN eskiydi" ve "dokunma koordinatsız loglanır" ifadeleri kanıtlanmış değildir. Gönderilen
  4 rakam PIN'in başıydı (eksik kayıt ya da yarım yazım); MotionEvent satırları kırpık incelendi.
