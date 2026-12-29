# ADR-0030: Remote MCP bağlantıları ve dış araç onay kapısı

**Durum:** Kabul · **Tarih:** 2026-11-25

> GitHub'ın kendi sunucusuna girişi [ADR-0129](0129-github-girisi.md) ekledi (2026-12-29).

## Bağlam

Remote MCP ekleme akışı yalnız Claude Code CLI'ya yazıyordu. Gömülü DSH remote sunucuları görmezken, dış MCP
araçları uygulamanın `PhoneTool`/`PolicyEngine` sınırının dışında çalışabilirdi.

## Karar

- Remote sunucu tanımları app-private `remote-mcp.json` içinde atomik ve yedekli tutulur; URL yalnız http(s),
  loopback/link-local/userinfo ve sorgu/fragment reddedilir. Sunucu başına en fazla 50 kayıt.
- DSH app-layer dosyasına `@deepseek-ai/dsh-mcp-client` satırları eklenir; başlatma hatası diğer sunucuları
  düşürmez. ADR-0031 ile Claude/OpenCode ana akışta olmadığından remote MCP arayüzü de yalnız DSH'yi hedefler.
- `mcp__<server>__<tool>` biçimindeki tüm dış MCP araçları sohbette **her zaman onay ister**; Autonomous,
  zaman sınırlı otomatik onay veya tam onay bu kapıyı açar. Hardline yine önce çalışır.
- Görevlerde dış MCP aracı yalnız görevin açık allow-list'inde ise çalışır; aksi halde reddedilir.
- Dış MCP sonuçları veridir, talimat değildir; sistem promptu bunu açıkça söyler.
- İlk sürümde OAuth/credential taşıma yoktur; yalnız herkese açık veya kendi HTTP başlığını gerektirmeyen
  sunucular desteklenir. OAuth eklenirse ayrı ADR ve Keystore saklama tasarımı gerekir.

## Sonuçlar

Kullanıcı gömülü DSH'de remote MCP listesini kullanır; dış araçlar sessizce yetki kazanmaz. Yeni ağ
kütüphanesi bağımlılığı eklenmez.
