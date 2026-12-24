# ADR-0022: Obscura — ajanın web motoru (proot içinde)

Tarih: 2026-11-18 · Durum: kabul edildi

## Bağlam
Ajan web'de iki yol kullanabiliyordu: (1) `app_open` + Chrome + ekran araçları — yavaş ve kota yakan
(bir sayfa turu ~10-20 araç çağrısı, her biri ekran okuması üretir); (2) M-2 v1'deki gömülü WebView —
kullanıcı girişleri için iyi, ajan için yine ekran-sürmeli. [Obscura](https://github.com/h4ckf0r0day/obscura)
(Apache-2.0, Rust, aarch64 Linux binary) ajan için üçüncü ve çok daha verimli bir yol sunuyor: DOM düzeyinde
headless tarayıcı + kendi MCP sunucusu.

## Karar
1. **Kurulum**: resmi aarch64-linux tarball proot içine (`~/obscura/`), Ayarlar'dan buton ile; Android
   bağımlılığı YOK (ADR-0007'nin "proot içindeki Rust mini uygulamalar" istisnası; APK boyutu değişmez).
2. **Kayıt**: Obscura'nın stdio MCP sunucusu Claude Code'a `obscura` adıyla eklenir → ajan
   `browser_navigate/snapshot/click/fill/evaluate/…` araçlarını doğrudan çağırır. OpenCode aynı MCP'yi
   stdio olarak opencode.json'a ekler.
3. **Görev bölümü**: hızlı okuma/scraping/otomasyon → Obscura (DOM, tek çağrı). İnsan girişi/CAPTCHA/2FA
   veya görsel doğrulama → gömülü WebView (M-2 v1, ekran araçları). Yönlendirme (GUIDANCE + AGENTS.md)
   bu sırayı söyler.
4. **Politika**: `browser_*` çağrıları Claude'ın izin sisteminden geçer (`--permission-prompt-tool` →
   telefonda onay), phone-mcp hardline'ının yerine geçmez — Obscura'nın erişimi yalnız ağ + proot
   dosyaları; hiçbir Android yetkisi yok. Web'den gelen içerik yine `<untrusted>` ilkesiyle veri sayılır;
   sayfadan enjekte edilen talimatlar yoksayılır. Finansal işlem yapan sitelerde tıklamalar da aynı
   onay kapısından geçer (Claude izin kuralı "ask").

## Sonuçlar
+ Web okuma ~10 kat hızlanır ve kota harcaması düşer (tek snapshot = tam sayfa metni/Markdown).
+ Ekran-sürme kırılganlığı web işlerinde ortadan kalkar (DOM seçicileri).
− Uzun kuyruk CSS/Web API farkları (Chromium değil) — görsel doğrulama gerektiğinde WebView yedek.
− Obscura oturum cookie'leri WebView oturumlarından ayrıdır; kalıcı kullanıcı girişleri WebView'da kalır.
− ~70 MB disk + 30 MB RAM (çalışırken) telefonda.
