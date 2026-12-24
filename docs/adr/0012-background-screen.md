# ADR-0012: Arka plan ekranı (Claude görünmeden çalışır)

**Durum:** Kabul · **Tarih:** 2026-11-02 · Dsh-Android'in "agent screen" yaklaşımı örnek alındı (Apache-2.0).

## Karar
- Shizuku user service (uid 2000) içinde, `com.android.shell` paketini taşıyan bir sistem Context'i ile güvenilir sanal ekran:
  `PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | ROTATES_WITH_CONTENT | DESTROY_CONTENT_ON_REMOVAL | TRUSTED`
  (+ API 33: `OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED | TOUCH_FEEDBACK_DISABLED`, + API 34: `OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED`).
  Görüntü `ImageReader`'a; klavye politikası yerel (klavye kullanıcının ekranında açılmaz).
- Uygulamalar `am start --display N` ile açılır; görev temizlenmez (taslaklar korunur), açık olan uygulama kullanıcı ona bakmıyorsa taşınır.
- Erişilebilirlik `getWindowsOnAllDisplays()` ile hedef ekranı okur; jestler `setDisplayId`; geri/ana ekran tuşları
  `input -d N keyevent`; ekran görüntüsü önce a11y, olmazsa sanal ekranın karesi.
- Öne al / geri gönder: `IActivityTaskManager.moveRootTaskToDisplay` (yoksa `am display move-stack`). Öne alınan görev hatırlanır.
- Arayüz: sohbette ve hızlı sohbette Arka plan/Ön plan anahtarı, saniyede bir yenilenen önizleme, "Öne al (kontrolü al)" ve
  "Claude'a geri gönder". Arka planda mavi kenar çerçevesi gösterilmez (kullanıcının ekranında iş yok).
- `screen_handoff` aracı: giriş/ödeme/captcha gibi adımları kullanıcıya devreder (uygulamayı öne alır).
- Arka plan ekranı "always unlocked" olduğundan telefon kilitliyken de ekran araçları çalışır.

## Doğrulama (Xiaomi 14T Pro, Android 16)
Display 20/21 oluştu; hesap makinesi arka planda açıldı, `9×6=54` arka planda hesaplandı (ana ekran değişmedi);
Öne al → Display 0'a durumuyla geldi; Geri gönder → Display 21'e döndü, önizlemede göründü.

## Sonuçlar
− Shizuku gerekir; yeniden başlatmadan sonra Shizuku çalıştırılana kadar arka plan modu ön plana düşer.
− Bazı uygulamalar sanal ekranda açılmayı reddedebilir (FLAG_SECURE ekranları siyah görünür) → `screen_handoff`.
− Arka plan uygulamalarının sesi kapatılmıyor (Dsh yapıyor; ileride `appops PLAY_AUDIO`).

## Not (2026-11-28, E5): ekran sırası
Ekran tek; sohbet turu ile zamanlanmış görev aynı anda ekran araçlarını kullanırsa birbirinin akışına dokunur. Motor
eklentisi `plugin-guard/screen-lease.js` ekranı aynı anda tek kök oturuma kiralar: ekran grubundaki araçlar (`image_ocr`
hariç) ve `app_open`/`app_launch`/`app_open_link` izin kararı `allow` çıktıktan sonra kirayı bekler (onay penceresi
beklemez, reddedilen çağrı kira almaz). Kira sahibin turu bitince ya da 90 sn ekran çağrısı olmayınca düşer; bekleyenler
sırayla alır; 10 dk'yı aşan bekleme "screen is busy" diye reddedilir. Protokol, `PhoneTool`, `PolicyEngine` değişmedi.
Spec: `docs/superpowers/specs/2026-11-28-screen-lease-design.md`.
