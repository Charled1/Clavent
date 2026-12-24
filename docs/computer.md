# Bilgisayardan erişim (M-9)

PC'deki ajan (Claude Code, OpenCode, herhangi bir MCP istemcisi) phone-mcp'nin telefon araçlarını kullanabilir.
Tek köprü: `adb forward` + token (PC → telefon; `adb reverse` ters yöndür, telefonu PC'ye bağlar). Telefon tarafındaki politika aynen geçerli: her araç çağrısı APK'daki
`PolicyEngine`'den geçer; Ask modunda READ dışı her çağrı telefonda onay kartı çıkarır (ADR-0065).

## Bağlantı

phone-mcp sabit bir portta dinlemez: her açılışta OS'in atadığı bir ephemeral loopback portu
kullanır (ADR-0072). Portu her oturumda yeniden bulman gerekir; token ve HMAC probe gerçek
kapıdır, portun bilinmesi tek başına hiçbir şey açmaz.

1. Telefonu bağla (USB veya kablosuz adb).
2. Gerçek portu bul:
   - Telefonda (her build'de çalışır): Ayarlar → MCP ve beceriler → Telefon sunucusu kartı
     "phone-mcp sunucusu: 127.0.0.1:<port>" satırını gösterir. Aynı karttaki "Bilgisayardan bağlan"
     bölümünden hazır Claude Code / OpenCode kopyalama eylemleri de bu portu doldurur.
   - Yedek (yalnız debuggable build; release'de `run-as` çalışmaz):
     ```
     adb shell run-as dev.claudephone cat files/phone-mcp.port
     ```
3. Portu PC'ye çevir (`<PORT>` yukarıda bulduğun değer):
   ```
   adb forward tcp:<PORT> tcp:<PORT>
   ```
4. Token'ı al — önce telefondan kopyala; `run-as` yalnız debuggable build yedeğidir:
   - Telefonda: Ayarlar → MCP ve beceriler → Telefon sunucusu kartı → "Bilgisayardan bağlan" →
     "Erişim anahtarını kopyala" (veya doğrudan "Claude Code komutunu kopyala" / "OpenCode yapılandırmasını
     kopyala"). Her kopya cihaz onayı (biyometrik veya ekran kilidi) ister; pano 60 saniye sonra
     token hâlâ oradaysa temizlenir. Aynı bölümdeki `adb forward` satırı token içermez, onaysız kopyalanır.
     Token'sız hazır parça için "PC kurulumunu kopyala": `adb forward` komutu + gerçek portu dolu
     MCP JSON'u kopyalar; JSON'daki `<PASTE_PHONE_MCP_TOKEN>` yerine token'ı kendin yapıştırırsın
     (bu parça token içermez, onaysız kopyalanır).
   - Yedek (yalnız debuggable build; release'de `run-as` çalışmaz):
     ```
     adb shell run-as dev.claudephone cat shared_prefs/phone_mcp.xml
     ```
   Token'ı Ayarlar → Güvenlik'ten yenilersen buradan tekrar al.
5. Doğrula:
   ```
   curl -s -H "Authorization: Bearer <TOKEN>" -H "Content-Type: application/json" ^
     -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"pc\",\"version\":\"0\"}}}" ^
     http://127.0.0.1:<PORT>/mcp
   ```

## PC ajanına bağlatma

- **OpenCode** — `opencode.json` içine (token'ı ortam değişkeninden ver; portu oturumda bulduğun değerle yaz):
  ```json
  "mcp": { "phone": { "type": "remote", "url": "http://127.0.0.1:<PORT>/mcp", "enabled": true, "oauth": false,
    "headers": { "Authorization": "Bearer {env:PHONE_MCP_TOKEN}" } } }
  ```
- **Claude Code**:
  ```
  claude mcp add -s user --transport http phone http://127.0.0.1:<PORT>/mcp --header "Authorization: Bearer <TOKEN>"
  ```

## Sınırlar

- `adb forward` yalnız adb ayaktayken yaşar; bağlantı kopunca yeniden çalıştır.
- Telefon uygulaması yeniden başlarsa port değişir; 2–5 adımlarını tekrarla.
- Onaylar **telefonda** çıkar: PC'den görev koşarken telefonun yanında ol ya da onayı telefonda beklet.
- Token'ı repoya, komut geçmişine, dosyaya yazma; PC ajanının `~/knowledge` benzeri bir yere de yazma.
