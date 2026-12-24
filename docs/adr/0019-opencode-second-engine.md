# ADR-0019: OpenCode ikinci ana motor olarak

Tarih: 2026-11-17 · Durum: kabul edildi

## Bağlam

Tek giriş yolu Claude aboneliğiydi (ADR-0001): `isLoggedIn` = `~/.claude/.credentials.json` dosyasının varlığı, sohbet ve görev akışının tamamı `claude -p` stream-json protokolüne bağlıydı. Kullanıcı OpenCode planını da ana motor olarak kullanmak istiyor (PLAN §11).

## Karar

1. **İki motor, bir seçici.** Ayarlar → Durum'da "Sohbet motoru" çipi. Claude Code kalır (uzun ömürlü süreç, stdin stream-json, `--resume`, Haiku yönlendirme); OpenCode **tur başına bir `opencode run --format json`** çalışır, `--session <id>` ile devam eder. Ayrı bir `AgentEngine` arayüzü yerine `ChatSession`'a `engine` parametresi ve parser yönlendirmesi eklendi: `StreamEvent`'ler her iki motor için ortak, UI katmanı değişmedi.
2. **Kurulum.** Ayarlar'dan buton, resmi `https://opencode.ai/install` betiği (tek binary `~/.opencode/bin/opencode`; node gerekmez). `OpenCodeConfig.write` `~/.config/opencode/opencode.json`'ı yazar: `mcp.phone` (remote, `oauth:false`, `Authorization: Bearer {env:PHONE_MCP_TOKEN}`) + `permission` (edit/bash/webfetch `deny`). Token config'te düz metin değil; çevre değişkeniyle verilir.
3. **İzin modeli A (PLAN §11).** OpenCode'un yerel araçları config'te `deny` — headless çalıştırmada `ask` otomatik reddedilir. Telefon MCP araçlarına OpenCode erişir ve **her çağrı APK'daki `PolicyEngine`'den geçer**: SENSITIVE onaylar, hardline, finans koruması aynen geçerli. `--permission-prompt-tool` eşdeğeri yoktur; telefon tarafındaki onay köprüsü zaten PolicyEngine'de yaşar, motordan bağımsızdır.
4. **Giriş.** OpenCode kendi OAuth'u (`opencode auth login`, uygulama terminalinde); algılama `~/.local/share/opencode/auth.json` (v1'de `auth list --format json` yoktur). Girişsiz de **ücretsiz modellerle** çalışır (cihazda doğrulandı); bu yüzden OpenCode modunda "giriş yapılmadı" terminal tuzağı yoktur.
5. **Otomasyon.** `TaskRunner` motoru seçer; OpenCode için `opencodeCommand` (`run --format json`) + `parseOpenCodeRun`.

## Cihaz doğrulaması (Faz 0, PLAN §11'de ayrıntılı)

OpenCode 1.19.6; `opencode mcp list` → "phone connected"; `run --format json` olayları `step_start` / `text` (tam yanıt tek part) / `tool_use` / `step_finish` (reason stop|tool-calls); her olayda `sessionID`. Headless'da `/sdcard` okuma isteği permission config'i tarafından reddedildi.

## Sonuçlar ve v1 sınırları

- OpenCode sohbetlerinde yanıt akışı (delta) yok: yanıt tek `text` partında gelir, ThinkingDots biterken görünür.
- Uygulama yeniden başlatınca OpenCode oturumu çekmecede listelenmez; yalnız canlı `--session` devamı çalışır (Claude tarafı `.jsonl` transkriptleriyle değişmez). Sonraki iterasyon: `opencode session list --format json` ile çekmece entegrasyonu.
- Model/efor çipleri OpenCode modunda gizlidir (hesap varsayılanı kullanılır).
- Seçenek B (`opencode serve` HTTP API + yerel araç onaylarını telefona köprüleme, tam Claude eşdeğeri) ileride ayrı değerlendirilir; yeni bağımlılık ve ADR gerektirir.
- CLAUDE.md kuralları aynen geçerli: `<untrusted>` sarmalı MCP sunucusunda motor bağımsız uygulanır; hardline APK'da; PolicyEngine tek geçiş noktası.
