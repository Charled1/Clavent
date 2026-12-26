# ADR-0065: Ask modunda her değişiklik kart ister; phone-mcp yalnız doğrulanmış porta gider

**Durum:** Kabul · **Tarih:** 2026-12-12

> ADR-0123 değiştirdi: `screen_do`, `screen_tap` ve `screen_type` artık `AUTO_OK` listesindedir.

## Bağlam

2.0 güvenlik incelemesi (raporlar `03-guvenlik-ve-gizlilik.md` F2/F5/F6, `01-mimari-ve-bakim.md` §D)
üç boşluk buldu:

- **F5:** ADR-0025 "Ask modunda değişiklik yapan araçlar onay ister" der, ama `PolicyEngine` yalnız
  SENSITIVE araçları karta çıkarıyordu; WRITE araçlar (örn. `clipboard_write`, `file_write`,
  outward olmayan `screen_tap`) kart görmeden çalışıyordu. Enjekte içerik bunları tetikleyebilirdi.
- **AutoPolicy:** `NEVER_AUTO` negatif listeydi; yeni bir araç listeye eklenmezse Autonomous modda
  sorusuz çalışırdı.
- **F2:** phone-mcp sabit `127.0.0.1:8765`'e bağlanır; başka uygulama portu önce kaparsa sunucu
  açılamaz ama motor yine token'la o porta bağlanıp Bearer'ı saldırganın soketine gönderirdi.

## Karar

- **Ask:** `PolicyEngine`, READ dışındaki her aracı `Approvals`'a sorar. Kartın yanıtını mod verir:
  Ask'te kart çıkar; Autonomous'ta yalnız `AutoPolicy.AUTO_OK` sessiz geçer; tam onayda kart yoktur;
  per-app "Her zaman sor" (AppAccess ASK) koşulsuz karttır; görev çağrıları allow-list'ten geçer.
  Kullanıcı kart üzerinde işaretlediyse 10 dakikalık "sorma" penceresi aynen kalır.
- **AutoPolicy pozitif allow-list:** `AUTO_OK` + `CARD_REQUIRED` (eski `NEVER_AUTO` sekizlisi, aynı
  içerik). `approves()` Autonomous'ta yalnız `AUTO_OK`'teki araçlara true döner; sınıflandırılmamış
  yeni araç sorar. Mevcut araçların Autonomous davranışı birebir korunur. Registry geneli test
  (kaynak taraması + canlı `tools/list`) her aracın sınıflı olmasını zorlar. Sonradan eklenen
  araçlardan dışarı gönderme/kalıcı kod kurma kapasitelileri (`miniapp_install`, `miniapp_rollback`,
  `connector_save`) `CARD_REQUIRED`'dadır; geri kalan yeni araçlar `AUTO_OK`'tedir.
- **Bind-first port:** `McpHttpServer.start()` önce istenen portu `BindRetry` geri çekilmesiyle dener;
  dolu kalırsa ephemeral porta düşer ve gerçek
  `boundPort`'u raporlar. KeepAliveService bu portu uygulama-özel `files/phone-mcp.port` dosyasına
  yazar (bind olmazsa siler). `EngineLaunch`, motor açılışında bu portu HMAC proof ile yoklar
  (`GET /phone-mcp/probe`, token asla gönderilmez); yalnız doğrulanmış porta URL + token verilir,
  aksi halde motor phone araçları olmadan ve token'sız başlar, hata diag loguna yazılır.
- **F6:** `OrionRecognitionService` exported kalır (sistem/varsayılan tanıyıcı bağlaması için) ama
  `android.permission.BIND_RECOGNITION_SERVICE` izniyle korunur.

## Sonuçlar

- Ask modunda hiçbir mutasyon kartsız gerçekleşmez; enjekte içerik WRITE araçlarını sessiz
  çalıştıramaz. Kendiliğinden `requestApproval` isteyen WRITE araçları Ask'te ikinci, ayrıntılı
  kartı da görebilir (bilinen kabul edilmiş maliyet).
- Yeni `PhoneTool` ekleyen geliştirici `AUTO_OK`/`CARD_REQUIRED` sınıflandırması yapmadan testleri
  geçemez; yapsa bile varsayılan fail-closed'dır.
- 8765 doluysa PC `adb reverse` akışı o portta çalışmaz; motor yine de kendi (ephemeral) portundan
  konuşur. Token, app'in bağlamadığı bir dinleyiciye gönderilemez.
- `PhoneTool`/`ToolResult` arayüzleri değişmez; `PolicyEngine.check` imzası aynı, davranış ADR-0025
  kararına yaklaştırıldı.
