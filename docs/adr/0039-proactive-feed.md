# ADR-0039: Proaktif akışı

**Durum:** Kabul · **Tarih:** 2026-11-28 · ADR-0015 (öneriler) ve ADR-0037 (karar modeli) üzerine.
Spec: `docs/superpowers/specs/2026-11-28-proactive-design.md`, plan: `docs/superpowers/plans/2026-11-28-proactive.md`.

## Bağlam
Kullanıcı, Orion'un sormadan "şunu fark ettim" demesini istiyor: bakılmamış mesajlar, cevapsız aramalar, değerli kampanyalar, ay sonu birikim tahmini, Vadeli sonuçları, ayrıca sohbette "bunu proaktif yap" dediği izlemeler. Aynı zamanda uygulama Telegram ya da SMS kampanyalarını fatura sanıyor, birçok bildirimi finans sayıyordu.

## Karar
- **Kod bulur, model yargılar (yaklaşım C):** bulucular (`proactive/Detectors`) saf fonksiyonlardır; kart sayılarını kod hesaplar. Web isteyen ve kullanıcının kendi istekleri `AgentTask.deliver = "feed"` olan görevlerdir.
- **Yönlendirme kapısı:** her aday NOTIFY / FEED / DROP olur. Karar modeli açıkken `DecisionHub.proactive` üzerinden Noul soruları sorulur: `urgent`, `valuable` ve bill/campaign adayında `bill_due`, `ad`. Eşikler 0.7 / 0.3. Cevap yoksa ya da kaynak finans/parola uygulamasıysa sabit kurallar: cevapsız arama ve fatura bildirim, kampanya düşer, gerisi akış.
- **Karar modeline giden alanlar:** uygulama etiketi, kart türü, `<untrusted>` sarmalında en çok 300 karakterlik özet. Banka uygulamalarının içeriği hiç gitmez.
- **Saklama:** `filesDir/proactive/feed.json` (en çok 200 kart, 14 gün) ve `muted.json`. Room yok, migration gerekmez.
- **Bildirim:** günde varsayılan 3 (0–5), sessiz saatlerde ve uygulama açıkken yok; metin yalnız türü söyler. Proaktif açıkken eski öneri bildirimleri susar.
- **Fatura düzeltmesi:** yalın "ödeme" fatura kelimesi değil; kampanya ifadesi, açık bir son ödeme tarihi yoksa faturayı geçersiz kılar. Bellek süzgeci finansı gönderen uygulamaya göre verir (SMS'te başlık gönderendir, orada başlık da sayılır). Karar modeli açıkken banka dışı fatura adayları modele de sorulur.
- **Yeni bağımlılık yok.**

## Sonuçlar
- Karar modeli kapalıyken de akış çalışır; yalnız kampanya kartları çıkmaz.
- Bakılmamış mesaj tespiti yalnız bildirimlere dayanır; uygulama yeniden başladığında hangi bildirimlerin durduğu, dinleyici yeniden bağlanana kadar bilinmez.
