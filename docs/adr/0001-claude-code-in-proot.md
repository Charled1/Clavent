# ADR-0001: Ajan motoru olarak proot içinde resmi Claude Code

**Durum:** Kabul — kısmen [ADR-0023](0023-embedded-dsh-engine.md) ve [ADR-0031](0031-dsh-only-main-engine.md) ile yerini aldı (varsayılan motor gömülü dsh; Claude Code isteğe bağlı Linux eklentisi) · **Tarih:** 2026-11-02

## Bağlam
Hedef, Claude aboneliğini kullanan, telefonda kod da yazabilen bir ajan. Dsh-Android benzeri uygulamalar kendi motorlarını
(DeepSeek/OpenAI uyumlu API) gömüyor; Claude aboneliği kullanılamıyor. Ajan döngüsünü (bağlam sıkıştırma, alt ajanlar,
izinler, hook'lar, oturum devamı) Kotlin'de yeniden yazmak aylar sürer.

## Karar
- proot (Debian arm64) içinde Node LTS + resmi Claude Code CLI çalıştırılır; kullanıcı `/login` ile aboneliğiyle girer.
- Android uygulaması Claude Code'u `claude -p --output-format stream-json --input-format stream-json` (veya Agent SDK) ile sürer.
- Onaylar `--permission-prompt-tool` ile `phone-mcp`'deki `approve` aracına, oradan Android onay ekranına yönlendirilir.
- Claude Code'un OAuth token'ı çıkarılıp başka bir istemcide kullanılmaz (kullanım koşulları ve kırılganlık).
- API anahtarı (BYOK) yalnızca yedek yoldur.

## Sonuçlar
+ Döngü, compaction, alt ajanlar, izin modları, hook'lar, CLAUDE.md, `--resume` hazır gelir.
+ Telefonda gerçek kodlama ortamı (git, gradle, python) mevcut.
− Claude Code'un proot'ta çalışması resmi destekli değil; P0'da doğrulanmalı, Node sürümü sabitlenmeli.
− Claude Code proot içindeki dosyaları (kendi settings.json dahil) değiştirebilir → güvenlik sınırı APK'ya taşınır (ADR-0002).
− Anthropic kullanım koşulları değişebilir; düzenli kontrol edilir.
