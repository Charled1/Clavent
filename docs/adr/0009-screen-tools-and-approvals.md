# ADR-0009: Ekran araçları ve telefon üzerinde onay

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
P1'in ilk dilimi: Claude'un telefonu kullanabilmesi (oku, dokun, yaz, kaydır, uygulama aç) ve dışa dönük eylemlerin
(gönder, öde, sil) kullanıcı onayına bağlanması. Tasarımda Dsh-Android'in ekran araçlarından ilham alındı
(stabil öğe id'leri, eylem sonrası "Effect" raporu, `screen_wait`, korumalı ekranı kullanıcıya devretme).

## Karar
- **AccessibilityService** (`PhoneAccessibilityService`): ağaç okuma, `ACTION_CLICK`/`ACTION_SET_TEXT`, jestler, global tuşlar,
  ekran görüntüsü (API 30+).
- **Araçlar:** `screen_read`, `screen_tap`, `screen_type`, `screen_swipe`, `screen_scroll`, `screen_key`, `screen_wait`,
  `screen_capture`, `app_list`, `app_open`. Biçim: `[e12] Button "Gönder" #send {click} @x,y`. Id'ler öğe değişmedikçe sabit.
  Her eylem `Effect` döndürür (`CHANGED | NO_CHANGE | SWITCHED_APP`) ve yeni ekranı ekler.
- **`PhoneTool.execute(args, ctx: ToolContext)`** — arayüz değişikliği: araç, tek bir çağrı için `ctx.requestApproval` ile onay isteyebilir.
- **Politika:** READ/WRITE çalışır (WRITE için ilk kapı Claude Code'un kendi izin sorusu); SENSITIVE her zaman telefonda sorar;
  DANGEROUS hiç çalışmaz; kilitliyken `needsUnlock` araçları kullanıcıya döner.
- **Hardline (kodda):** finans/banka uygulamalarında ekran yazma araçları kapalı; etiketi gönder/öde/sil/onayla… olan dokunuşlar ve
  arama alanı olmayan `submit` her zaman telefonda onay ister. Regex'ler ICU uyumlu (satır içi Unicode bayrağı yok; test korur).
- **Onay arayüzü:** yüksek öncelikli bildirim (İzin ver / Reddet) + uygulamadaki Kurulum sekmesinde kart. 60 sn cevapsız = ret.
  Alıcı `exported=false`; cevap yalnızca kullanıcının dokunuşundan gelir, proot'tan gelemez.
- **Claude Code yapılandırması:** `~/.claude/CLAUDE.md` içine yönetilen telefon rehberi bloğu, `settings.json`'a okuma araçları
  için allow listesi (kolaylık; agent değiştirebilir, güvenlik sınırı değildir).

## Sonuçlar
+ Claude telefonu id ile güvenilir biçimde kullanır; boşa tekrarlar "nothing changed" ile kesilir.
− Etiket tabanlı "dışa dönük" tespit sezgiseldir: yanlış pozitif (hesap makinesindeki "sil") onay ister; yanlış negatif olabilir.
  Liste `Hardline.kt` içinde büyütülür.
− Ekran araçları kilitli ekranda çalışmaz (P4: root/sanal ekran).

## Ek (2026-12-04, A9): ret sebebi
Onay "ret" olarak döndüğünde model her durumda "kullanıcı reddetti" görüyordu; oysa çoğu ret kullanıcıdan gelmiyordu
(60 sn cevapsız, kart gösterilemedi, sohbet turu bitti, görev izin listesi, hardline, iç hata). Ajan bu yüzden yanlış
sonuç çıkarıp kullanıcıya "reddettiniz" diyordu.
- `Approvals.ask(...)` → `ApprovalAnswer(allowed, refusal)`; `Refusal` kodları: `user_denied`, `approval_timeout`,
  `approval_unavailable`, `turn_ended`, `task_allow_list`, `hardline`, `approval_error`. `request()` geriye uyumlu kalır
  (varsayılan `ask` = `request`), `PolicyEngine` arayüzü değişmez.
- `ApprovalCenter` kartın kullanıcıya ulaşıp ulaşamayacağını (ön planda mı, onay bildirimleri açık mı) cevap beklemeden önce
  kaydeder; cevapsız kalırsa `approval_timeout` ile `approval_unavailable` ayrılır.
- DSH köprüsü: `approval/request` cevabına `reason` eklenir; motor yaması 93 bunu plugin-guard'a iletir, guard koda göre
  modele doğru metni verir. "Kullanıcı reddetti" yalnızca `user_denied` (veya kodsuz eski cevap) için söylenir.
- Ret/izin kararı ve hardline değişmez; yalnızca açıklama metni değişir.
