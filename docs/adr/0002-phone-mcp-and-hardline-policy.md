# ADR-0002: phone-mcp ve APK'da yaşayan hardline politika

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
Claude Code telefon yeteneklerine (ekran, bildirim, SMS, ayarlar) erişmeli. Ajan proot içinde kendi config dosyalarını
düzenleyebildiği için Claude Code izin kuralları tek başına güvenlik sınırı olamaz.

## Karar
- APK içinde Kotlin ile yazılmış bir MCP sunucusu (`phone-mcp`) çalışır: Streamable HTTP, yalnızca `127.0.0.1`,
  rastgele bearer token ile (kalıcı; `claude mcp add` kaydı yeniden başlatmada bozulmasın diye. Arayüzden yenilenebilir).
  Tarayıcıdan gelen istekler `Origin` host'u tam eşleşmeyle kontrol edilerek reddedilir (DNS rebinding).
  Claude Code bunu proot'taki `claude mcp add --transport http` kaydı üzerinden kullanır.
- Her araç çağrısı `PolicyEngine`'den geçer. Hardline blocklist `policy/Hardline.kt` içinde sabittir.
- Claude Code izin kuralları (allow/deny/ask) kullanım kolaylığı içindir; hardline ise son savunma hattıdır.
- Hardline kurallarının kendisi APK'dadır; ajan bunları hiçbir yolla değiştiremez. Bütçe/limit dosyaları ise `/sdcard`
  altında **öneriseldir** (ajan teknik olarak değiştirebilir; bu bilinir — S-7, 2026-11-18). Asıl finansal koruma:
  finans uygulamalarında ekran aracı çalışmaz, dışa dönük dokunuşlar telefonda onay ister, hardline shell reddi.

## Sonuçlar
+ Ajan kendi izin dosyasını değiştirse bile kritik kurallar çalışır.
+ Araç metadata'sı (risk, effect, needsUnlock, tier) tek yerde.
− Hardline değişikliği APK derlemesi gerektirir (bilinçli sürtünme).
