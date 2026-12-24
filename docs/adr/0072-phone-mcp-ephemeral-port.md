# ADR-0072: phone-mcp ephemeral portta dinler; token ve HMAC probe tek kapı

**Durum:** Kabul · **Tarih:** 2026-12-14 · **Kapsam:** ADR-0065'in port tercihini değiştirir; bind-first, port dosyası ve HMAC probe akışı aynen kalır.

## Bağlam

ADR-0065 (F2) token'ın bir squatter'a gönderilmesini kapattı: sunucu önce istenen portu `BindRetry`
ile dener, dolu kalırsa ephemeral porta düşer; motor yalnız HMAC probe ile doğrulanan porta
URL + token alır. Ama üretim kablolaması (`KeepAliveService` → `McpHttpServer`) port vermediği için
varsayılan **sabit 8765**'e bağlanıyordu. Sabit port, aynı cihazdaki her yerel uygulamaya dinleyicinin
nerede olduğunu önceden söyler; PC `adb reverse` akışı da bu sabite dayanıyordu
(`docs/computer.md`). ROADMAP'taki "Sabit 127.0.0.1:8765 portu" maddesi bunu açık güvenlik borcu
olarak işaretledi. Denetim: `docs/security/sec2-adr0065-audit.md`.

## Karar

- **Varsayılan port yok:** `McpHttpServer` kurucusunun varsayılanı 0 — OS, loopback için o an boş
  bir ephemeral port atar. Üretim her açılışta rastgele, tahmin edilemez bir portta dinler.
  Açıkça port veren çağıranlar (testler) ADR-0065 akışını korur: önce istenen port `BindRetry`
  geri çekilmesiyle, dolu kalırsa ephemeral fallback; `boundPort` her zaman gerçekten bağlananı söyler.
- **Sabit ad/kısayol yok:** `McpHttpServer.DEFAULT_PORT` sabiti ve
  `AppLayerPatch.defaultPhoneMcpUrl()` kaldırıldı. URL yalnız doğrulanmış porttan türetilir
  (`PhoneMcpEndpoint.urlFor(port)` / `AppLayerPatch.phoneMcpUrl(port)`); sabit URL üreten bir kod
  yolu kalmadı.
- **Akış değişmez:** `boundPort` → uygulama-özel `files/phone-mcp.port` (bind olmazsa silinir) →
  `EngineLaunch` açılışta `PhoneMcpWait.awaitVerified` + HMAC probe (token asla gönderilmez) →
  yalnız doğrulanmış porta URL + token; aksi halde motor phone araçları olmadan ve token'sız başlar,
  hata token'sız diag loguna yazılır. Port ile token aynı log satırında asla görünmez.
- **Rastgele port tek başına sınır değildir:** Gerçek kapılar aynen durur — yalnız `127.0.0.1`
  dinleme, sabit-zamanlı bearer karşılaştırması, görev tokenları ve port-bağlı HMAC probe.
  Ephemeral port yalnız keşif yüzeyini kaldırır.
- **PC akışı dinamik porta geçer:** Sabit-port ayarı eklenmedi (tahmin edilebilir dinleyiciyi geri
  getirirdi). Dış istemcinin ihtiyacı sabit port değil, *bilinen* porttur: gerçek port Ayarlar
  kartında gösterilir ve debuggable build'de `run-as dev.claudephone cat files/phone-mcp.port`
  ile okunur; `adb forward tcp:<port> tcp:<port>` o portla yapılır (`docs/computer.md`; 2026-12-14 düzeltme: reverse ters yöndü).

## Reddedilenler

- **Kullanıcı ayarı olarak sabit port:** Squat yüzeyini ve yanlışlıkla açık kalan sabit dinleyiciyi
  geri getirir; keşif, aynı işi ayarsız görür.
- **Uygulama-içi rastgele port seçip bağlama:** Seçim ile bind arasındaki yarışta port kapılabilir;
  OS'in ephemeral ataması yarışı ortadan kaldırır, ADR-0065 fallback'i de yedek olarak durur.

## Sonuçlar

- Yerel hiçbir uygulama phone-mcp'nin portunu önceden bilemez; bulsa bile bearer token + probe
  olmadan ne bağlanabilir ne token alabilir.
- Motorun aldığı URL her açılışta o çalışmanın gerçek portunu taşır (test: `:engine`
  `PhoneMcpPortConfigTest`); tokensız/yanlış tokenlı istek 401 alır (`:mcp`
  `McpHttpServerBindTest`).
- `PhoneTool`/`ToolResult`/`PolicyEngine` arayüzleri değişmez. Yeni bağımlılık yok.
