# ADR-0050: Araç metadata'sı — giriş araçları, toplu çalıştırma, eylem fiili

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı onayı 2026-12-05)

## Bağlam
Araştırma 8.4 (1b.4) `PhoneTool`'a `entry`, `batchable`, `approvalRisk`, `reportsEffect`, `verb` ve grupları istiyordu.
Kodla karşılaştırınca yarısı zaten var:
- **Gruplar var:** `PhoneTool.group` (files, apps, screen, system, notifications, comms, media, clipboard, browser,
  rules, health, sports…) ve dsh `load_tools` bunları katalogda tek satırla gösterip istendiğinde yüklüyor
  (`plugin-mode/deferred.js`). İlk turda tüm şemalar gitmiyor.
- **`approvalRisk` var:** `Risk` (READ/WRITE/SENSITIVE/DANGEROUS) + açıklamanın son satırındaki politika satırı.
- **`reportsEffect` var:** her `ToolResult` `Effect` taşıyor (ADR-0040).

Eksik olan: bir grubu yüklemeden "bu gruptaki tek giriş aracı" bilgisi, hangi araçların bir mesajda güvenle birlikte
çağrılabileceği ve eylem fiili (onay kartında ve denetimde tutarlı ad).

## Karar (önerilen)
`PhoneTool`'a üç varsayılanlı alan (**arayüz değişikliği**, mevcut araçlar değişmeden derlenir):
- `entry: Boolean = false` — grup yüklenmeden de çekirdekte bulunan araç (ör. `screen_read`, `notif_list`,
  `file_list`, `contact_find`). Katalog satırı "giriş: screen_read" der; model tek araçla başlar, gerisini yükler.
- `batchable: Boolean = risk == READ` — aynı mesajda paralel çağrı güvenli mi. Ekran araçları (`screen_*`) false:
  tek ekran sırayla değişir. dsh tarafı `batchable=false` araçları sıraya alır.
- `verb: String = name` — onay kartı ve denetim satırındaki eylem adı ("gönder", "sil", "dokun").
Yeni grup açılmaz; `finance` adı mevcut `futures`/`budget` gruplarının üst etiketi olarak katalogda gösterilir.

## Sonuçlar
- İlk istek daha küçük (giriş araçları + katalog); paralel ekran çağrısı yarışı yapısal olarak kalkar.
- `AppLayerPatch` metadata'yı dsh'e `_meta` alanında iletir; `deferred.js` okur. Motor testi eklenir.

## Reddedilen
- `routable` (Mika): Orion'da yönlendirici yok, ihtiyaç yok.

## Uygulama notu (2026-12-05)
- `PhoneTool.entry` / `batchable` / `verb` varsayılanlı (`entry` = `ToolMeta.ENTRY`: screen_read, notif_read, file_list,
  contact_find, app_list). Onay kartı başlığı `verb` kullanır.
- `tools/list` her araca `_meta {group, risk, entry, batchable, verb}` ekler. `AppLayerPatch` yerine motor yaması 26
  (`dsh-mcp-client`) `_meta`'yı araç tanımında `meta` olarak tutar.
- Telefonda `androidBridge` yok; bu yüzden ekran kilidi (screen lease), katalog grupları ve giriş araçları bugüne kadar
  telefon araçlarını tanımıyordu. `plugin-guard/tool-meta.js` ve `plugin-mode` artık köprü yoksa `meta`'ya bakar.
- `batchable=false` araçlar (ekran, yazma) aynı kök oturumda sırayla çalışır (`SerialQueue`). Koruma katmanının
  `risk === 'sensitive'` kontrolü bilinçli olarak `meta`'ya bağlanmadı: onay davranışı değişmesin.
- `finance` üst etiketi yapılmadı: katalogda `futures` ve `budget` ayrı satır olarak kalıyor (ihtiyaç görülmedi).
