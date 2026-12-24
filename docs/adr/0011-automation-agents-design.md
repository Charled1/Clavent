# ADR-0011: Otomasyon, diğer ajanlar ve tasarım sistemi

**Durum:** Kabul · **Tarih:** 2026-11-02

## Otomasyon
- Görev = ad + prompt + tetikleyici (`daily HH:mm`, `interval ≥ 5 dk`, `notification` paket/metin, `manual`). Uygulama
  deposunda (`tasks.json`), proot'ta değil: agent görevleri yalnızca onaylı `task_*` araçlarıyla değiştirir.
- `TaskRunner` KeepAliveService içinde: 30 sn'de bir zaman tetikleyicilerini, `NotificationStore.posted` ile bildirimleri izler;
  görevler sırayla tek seferlik `claude -p … --output-format json --permission-prompt-tool mcp__phone__approve` ile çalışır,
  sonuç bildirim olarak gelir. Günlük görev saatinden 1 saatten fazla kaçırıldıysa ertesi güne kalır (geç patlamaz).
- Araçlar: `task_list` (okuma), `task_create` (telefonda onay), `task_delete`, `task_run`.

## Diğer ajanlar
- Ajan = ad + proot içinde çalışan bash komut şablonu (`$PROMPT`). Ayarlar'da kullanıcı tanımlar (uygulama deposu).
- Hazır şablonlar: jcode (`jcode run "$PROMPT"`, kurulum `curl -fsSL https://jcode.sh/install | bash`; OpenRouter/OpenAI-uyumlu
  sağlayıcılar `jcode provider add` ile), Qwen Code, OpenCode, Codex, Gemini CLI — komutlar her aracın belgelenen
  etkileşimsiz modudur; sürüm farkında Ayarlar'dan düzenlenir.
- Araçlar: `agent_list`, `agent_run` (çıktı `<untrusted>`). Not: jcode MCP'de yalnız stdio destekler, phone-mcp'yi (HTTP) görmez.

## Tasarım sistemi
- Dsh-Android'in DeepSeek web token portundan esinlenildi: tek renk marka (açıkta siyaha yakın / koyuda beyaza yakın),
  mavimsi gri nötrler, 0,5 dp hairline, 8/12/16/20/28 dp köşeler; vurgu rengi Claude turuncusu.
- `ui/theme`: `ClaudePhoneTheme`, `Cp.colors`, `Group`/`GroupRow` (başlığı kartın üstünde ayar grupları), `StateDot`, `Tag`.
- Sohbet: kullanıcı balonu açık vurgu tonunda, araç adımları disclosure satırı, tek hairline kart içinde composer, boş sohbette
  karşılama + örnek istekler.

## Tasarım sistemi v2 (1.0.0)
- `ui/theme/Tokens.kt`: `Space` (4 dp ızgara, 48 dp dokunma alanı) ve `Motion` (yaylı hareket, kısa solmalar).
- `ui/theme/Icons.kt`: `CpIcons` — kod içinde çizilen 24 dp, 1,75 px çizgili ikon seti; emoji/harf simgeler kaldırıldı.
  `material-icons` bağımlılığı eklenmedi.
- `ui/theme/Components.kt`: `CpIconButton`, `CpTopBar`, `CpChip`, `CpButton`, `ThinkingDots`.
- Sohbet: yanıt yazılırken akar (`--include-partial-messages`), liste yalnızca kullanıcı alttayken takip eder,
  son yanıtın altında kopyala/paylaş/yeniden dene, kod bloğunda dil etiketi + kopyala.
- Telefona kurulan derleme `release` türüdür: hata ayıklanamaz, R8 ile küçültülmüş, debug anahtarıyla imzalı
  (`./gradlew assembleRelease`).

## Ek düzeltmeler
- `approve` sonucu ham JSON olmalı (`ToolResult.raw`): "effect:" eki Claude Code'da "invalid permission result" hatası veriyordu.
- Finans sezgiselinden kullanıcı muafiyeti (ör. "Wallet" harcama uygulaması) — yalnız Ayarlar'dan.
- "Ekran kontrolünü koru": başka uygulama (DSH) erişilebilirlik listesini kendisiyle değiştirirse Shizuku ile kendimizi geri ekleriz
  (ekler, kimseyi silmez; isteğe bağlı).
