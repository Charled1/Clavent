# ADR-0010: Sohbet arayüzü ve günlük kullanım katmanı

**Durum:** Kabul · **Tarih:** 2026-11-02

## Karar
- **Sohbet motoru:** `claude -p --input-format stream-json --output-format stream-json --verbose --permission-prompt-tool mcp__phone__approve
  [--model X] [--effort Y] [--resume ID]` proot içinde uzun ömürlü süreç. Model/efor değişince süreç kapanır, sonraki mesaj aynı
  oturumu `--resume` ile sürdürür. Efor varsayılanı `medium` (kota).
- **İzinler:** Claude Code'un izin soruları `approve` aracına → `ApprovalCenter` (bildirim + sohbet içi kart). Telefon araçları (`mcp__phone__*`)
  burada geçer çünkü phone-mcp kendi politikasını/hardline'ını her çağrıda uygular; salt okunur yerleşikler geçer; Bash/Edit/Write/WebFetch sorulur.
- **Otomatik onay:** Kapalı / 30 dk / Sürekli. Hardline (finans uygulamaları, yasaklı shell) her modda geçerli; her otomatik onay loglanır.
- **Sohbeti sürdürme:** `notif_wait` (yeni bildirim bekler) + `notif_reply` (RemoteInput ile bildirimden yanıt). Rehber CLAUDE.md'de.
- **Ekler:** dosyalar `~/uploads`'a kopyalanır, resimler küçültülüp mesajda base64 görsel olarak da gider.
- **Geçmiş:** Claude Code'un kendi transkriptleri (`~/.claude/projects/-root/*.jsonl`) sol menüde; açınca `--resume`.
- **`/` paleti:** init'in `slash_commands` listesi + diskteki skill/komutlar; uygulama komutları `/yeni`, `/gecmis`, `/mcp`, `/mcp-ekle`, `/skill-yukle`.
- **Giriş noktaları:** yüzen balon (durum rengi + durum yazısı), Quick Settings tile, metin seçimi (PROCESS_TEXT), paylaş menüsü.
- **Görünürlük:** ekran araçları çalışırken accessibility overlay ile ekran kenarında mavi çerçeve (Dsh'deki gibi); balonun yanında
  `AgentStatus` metni ("Ekranı okuyor…").
- **Ayarlar:** Durum, Claude (model/efor/otomatik onay/sesli yanıt), Yetenekler (grup kapatma → politika reddeder), Telefon izinleri,
  Arka plan (pil, otomatik başlatma, Shizuku arka plan ayarları), Açma yolları, Görünüm, Güvenlik, Hakkında. Dsh'nin ayar yapısı örnek alındı.
- **Terminal:** yalnızca giriş yapılmamışken sekme olarak görünür; sonra Ayarlar/Teşhis'ten "Gelişmiş: terminal".
- **Shizuku:** Dsh'deki gibi UserService + AIDL; `android_shell` aracı (SENSITIVE, her zaman onay) ve tek tuşla arka plan ayarları.

## Sonuçlar
+ Günlük kullanım terminalsiz; her uygulamanın üstünden erişim.
− Sesli uyandırma (wake word) yok: Porcupine erişim anahtarı gerekir (ADR-0006). Şimdilik balon basılı tut / sohbetteki 🎤.
− Sohbet ve terminal aynı anda aynı oturumu kullanırsa çakışabilir.
