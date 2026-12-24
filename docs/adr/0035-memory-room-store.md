# ADR-0035: Ekran hafızası, bildirim geçmişi ve özetler Room'da

Durum: Kabul (2026-11-26). ADR-0013'ün depolama kısmının yerini alır; ADR-0013'ün yakalama ve gizlilik kuralları
geçerli.

## Bağlam
ADR-0013 ekran hafızasını Obsidian kasasında gün başına Markdown olarak tutuyordu; indeks yoktu, arama tüm dosyaları
okuyordu. Kullanıcı Obsidian bağımlılığı istemiyor ve ajanın hatırlanması gerekeni hızlı bulmasını istiyor. Bütçe
aynı gerekçeyle Room'a geçti (ADR-0034); Room bağımlılığı zaten var, yeni bağımlılık yok.

## Karar
- Ayrı veritabanı `memory.db` (`dev.claudephone.memory.db.MemoryDatabase`, v1, şema `app/schemas/` altında):
  `screen_note` + FTS4 `screen_note_fts`, `notification_note`, `digest` + FTS4 `digest_fts`.
- FTS dizini katlanmış metin üzerindedir (`VaultStore.fold`); sorgu her kelime için önek eşleşmesidir.
- Erişim `ScreenNotes`, `NotificationHistory`, `DigestStore` arayüzleriyle; dosya tabanlı sınıflar yalnız tek
  seferlik göçte okunur ve hiç yazılmaz.
- Açık hafıza şifreli `ProviderSecrets`'ta kalır.

## Sonuçlar
- Veri paylaşılan depolamadan uygulamanın özel alanına geçer: başka uygulamalar (depolama izni olanlar) ekran
  geçmişini artık okuyamaz. Hafıza için depolama izni gerekmez.
- Obsidian'da görüntüleme biter; özet uygulama içinden gösterilir.
- Arama kelime ortası eşleşmesini kaybeder ("yurticikargo" ≠ "kargo").
- Şema değişikliği = migration + migration testi (CLAUDE.md kural 10).
