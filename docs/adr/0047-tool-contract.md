# ADR-0047: Araç ortak sözleşmesi — hata kodları, dry_run, undo_token, yazma doğrulaması

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı onayı 2026-12-05)

## Bağlam
Mika raporu (R23, R26–R28) ve PLAN-2026-12-04 §2 "ortak sözleşme önce" diyor. Bugün parçalar var ama dağınık:
- Hata metinleri kısmen kodlu (`NOT_FOUND:` 20 yerde, `REFUSED:` 7, `ALREADY_CLOSED`, `NOT_CANCELLABLE`,
  `REAL_NOT_PAPER`, `ALREADY_EXISTS` birer); diğer hatalar serbest cümle. Model hatayı ayırt edemeyince yeniden dener.
- Geri alma yalnız dosyada var (`file_delete` → çöp + `file_restore path=…`); diğer yazmalarda yok.
- Yazma sonrası okuma ADR-0040 `Verification` ile var ama her yazma aracı doldurmuyor.
- "Ne olacağını göster ama yapma" (`dry_run`) hiç yok; model riskli bir yazmayı denemeden önce soramıyor.

## Karar (önerilen)
1. **Ayrık hata kodları:** başarısız her sonuç `KOD: açıklama` ile başlar. Sabit liste (`mcp/ErrorCode.kt`):
   `NOT_FOUND, ALREADY_EXISTS, ALREADY_CLOSED, NOT_CANCELLABLE, REAL_NOT_PAPER, REFUSED, NO_PERMISSION, LOCKED,
   NEEDS_USER, INVALID_ARGUMENT, NO_CHANGE, UNAVAILABLE, CLOUDFLARE_BLOCKED, FAILED`. Sözleşme testi kayıt defterindeki
   her aracın hata yollarını taramaz (statik değil); bunun yerine `ToolResult` için `fun failed(code, msg)` yardımcısı
   gelir ve `Effect.FAILED` dönen yeni kod yalnız bunu kullanır. Eski serbest metinler dokunuldukça taşınır.
2. **`dry_run`:** `PhoneTool`'a varsayılanı null olan `fun preview(args): String?` eklenir (**arayüz değişikliği**).
   `preview` veren araçların şemasına kayıt defteri `dry_run: boolean` ekler; `dry_run=true` çağrı PolicyEngine'den
   geçer (hardline ve kapalı grup yine reddeder) ama onay sormaz, aracı çalıştırmaz, `preview` metnini
   `Effect.NO_CHANGE` ile döner. İlk araçlar: `file_move`, `file_delete`, `sms_send`, `calendar_delete`,
   `portfolio_remove_trade`, `futures_paper_close`.
3. **`undo_token`:** geri alınabilir yazma sonucu `undo=u-xxxxxxxx` satırı taşır. Belirteç bellekteki `UndoLedger`'da
   (30 dk, süreç ölünce düşer; diske yazılmaz) ters çağrıya eşlenir. Yeni araç `undo(token)` ters çağrıyı **aynı
   PolicyEngine'den** geçirir (onay gerekiyorsa yine sorar). Belirteç tek kullanımlık. İlk araçlar: dosya taşı/sil
   (mevcut çöp), takvim ekle/düzenle, bütçe/portföy ekle/sil, hafıza ekle/sil. Gerçek vadeli emir, SMS ve arama
   geri alınamaz; bunlar belirteç vermez ve açıklamada söyler.
4. **Yazma doğrulaması (R23):** `Risk.WRITE`/`SENSITIVE` olup `Effect.CHANGED` dönen her araç `verification`
   doldurur (geri okuyamıyorsa `UNVERIFIED`). Kayıt defteri testi bunu yeni araçlar için şart koşar (izin listesiyle).
5. **Dosya (R26–R27):** `file_write` (`mode=replace|append|insert_at`, `line`; üzerine yazma için `overwrite=true`),
   `file_stats` tek dosyada `exists/size/modified` döner. Kök ve standart klasör kuralları (`FileRules`) aynen geçerli.

## Sonuçlar
- `PhoneTool` arayüzü bir varsayılan metotla büyür; mevcut araçlar değişmeden derlenir.
- Model riskli yazmadan önce `dry_run`, hatadan sonra koda göre karar verebilir; geri alma tek kapıdan geçer.
- `UndoLedger` diske yazılmadığı için yeniden başlatmada geri alma kaybolur (bilinçli: eski belirteç yanlış veriye
  uygulanmasın).

## Reddedilen
- Her araca elle `dry_run` parametresi: tekrar ve unutma riski. - Diske kalıcı undo: eski belirteç bayat veriyi bozar.

## Uygulama notu (2026-12-05, ilk dilim)
- `dry_run`, `PhoneTool`'a metot eklenerek değil ayrı `DryRunnable` arayüzüyle yapıldı: `PhoneTool` hiç değişmedi.
  phone-mcp şemaya `dry_run` ekler; kuru çağrı onay sormaz, aracı çalıştırmaz, DANGEROUS yine reddedilir.
- İlk dilimde `dry_run` + `undo_token`: `file_write` (yeni), `file_move`, `file_delete`. `undo` aracı ters çağrıyı
  phone-mcp üzerinden yollar (aynı politika). Takvim, bütçe, portföy ve hafıza yazmaları sonraki dilimde.
- Yazma doğrulaması: kayıt defteri testi yerine phone-mcp, `CHANGED` dönüp `verification` boş bırakan yazmayı
  (yalnız araç adıyla) günlüğe yazar; eksikler oradan bulunup kapatılır.
- `ErrorCode` + `failed()` eklendi; yeni kod bunu kullanır, eski metinler dokunuldukça taşınır.
- `file_stats` tek dosyada `exists/folder/modified` da döner (R27).
