# Clavent PC: Windows programının yapım planı

Tarih: 2 Ocak 2027 · Ayrıldığı nokta: `main` `1167d73` · Karar kaydı: [ADR-0135](docs/adr/0135-pc-yonetici.md) (öneri) · Çizimler: Clavent PC tasarımı (proje sahibinde)

Bu belge tek başına yeter. Proje sahibi, Codex ya da Claude Code bunu okuyup 1. adımdan başlayabilir; önceki konuşmaları bilmesi gerekmez.

**İşaretler.** `[depo]`: bu depodaki dosyada görüldü. `[belge]`: üreticinin kendi sayfasında okundu, çalıştırılmadı. `[T3]`: T3 Code'un açık kaynağında görüldü. `[denenmedi]`: hiçbir yerde doğrulanmadı, ilk kullanılan adımda sınanır.
Bu planı yazarken hiçbir ajan Clavent'e bağlanmadı, bu depoda hiçbir şey derlenmedi.

## Kodlayan ajan için kısa kurallar

1. Adımları sırayla yap. Her adım ayrı dal ve ayrı PR'dır; geçme ölçütü gerçekten koşmadan sonraki adıma geçme.
2. [DEVAM.md](DEVAM.md) içindeki kurallar burada da geçer: çalışma `main` üstünde küçük PR'larla, sürüm numarası ve yayın proje sahibinin, `Charled1/marrow` deposuna yazma, yeni kütüphaneden önce proje sahibine sor, depoya anahtar ya da kişisel veri koyma.
3. Telefon sürümünden hiçbir özellik düşmez. Ortak bir modüle dokunan adımda telefonun testleri de koşar.
4. Claude, ChatGPT, Google ya da başka bir hesabın giriş dosyasını okuma, kopyalama, taşıma. Giriş her zaman o programın kendi işidir.
5. Testler ücretli model çağırmaz. Sahte ajan programı kullan (1. adım). Gerçek ajanla deneme ayrı, elle ve küçük yapılır.
6. Kod ve tanımlayıcılar depodaki gibi İngilizce, ekrandaki yazı Türkçe ve İngilizce. Görünüm [DESIGN.md](DESIGN.md) kurallarına uyar.
7. Bir komutun ya da alanın adı burada yazandan farklı çıkarsa kurulu programın kendi yardımına ve şemasına uy, bu belgeyi de düzelt.

## 1. Ne yapıyoruz

Clavent PC bir **yöneticidir**. Kullanıcının bilgisayarında zaten kurulu olan Claude Code, Codex ve öteki ajanları çalıştırır, işi aralarında böler, izin sorularını tek yerde toplar, sonuçları birleştirir. Yanlarında kullanıcının kendi kurduğu botlar çalışır.

| PC'de var | PC'de yok |
|---|---|
| Ekipler, işler, kod ve video masası | Bütçe, Sağlık, Vadeli, Yatırım, Spor, Hedefler |
| Kullanıcının kendi botları | Günlük yaşam kartları, sabah özeti |
| Her ajana ayrı model, aynı anda çok model | Telefonun ekranını kullanan araçlar (ekran telefonda kalır) |
| İzin kartları ve Kayıt | "Claude ile giriş" gibi bir düğme |
| Ajanların bu bilgisayarı kullanması ve karar modeli (bölüm 8a) | |

Yaşam alanları telefonda bugünkü gibi sürer. İş yalnız kod değildir: video, araştırma, sunum ve oyun aynı düzenle yürür.

## 2. Değişmeyecek kurallar

- **K1. Kendi CLI'ı olan herkes aynı yoldan bağlanır.** Claude Code, Codex, Antigravity, Grok Build, Copilot, OpenCode ve sonradan eklenecekler: Clavent kurulu programı açar, işi verir, cevabını dinler. Kullanıcı o programın içinde kendi hesabıyla girer, kullanımı kendi planından düşer. Program değiştirilmez, giriş yollarından hiçbiri kapatılmaz, girişi Clavent'e taşınmaz.
- **K1a. Adres ve anahtar yalnız CLI'ı olmayanlar içindir:** yerel modeller, yalnız API'si olan sağlayıcılar, ses ve müzik modelleri. CLI'ı olan bir sağlayıcıda da kullanıcı isterse anahtar ekleyebilir, ama önerilen yol CLI'dır.
- **K2. Önce kullanıcının ajanları.** Yardımcı gereken iş önce kullanıcının kurduğu ajanlara sorulur. Uyan yoksa kullanıcının seçtiği kural işler (bölüm 6).
- **K3. Her ajan ayrı kopyada.** Kod yazan iki ajan aynı klasörde çalışmaz. Ana koda almak kullanıcının onayıdır.
- **K4. Tek izin kapısı.** Her soru aynı karta düşer. Kartın cevabı yoksa cevap "hayır"dır.
- **K5. Para önce sorulur.** Anahtardan para düşüren her parça başlamadan tutarıyla sorar.
- **K6. Kanıt.** "Bitti" ancak test, dosya ya da görüntüyle yazılır. Kanıt yoksa "doğrulanamadı" yazılır.
- **K7. Kayıt.** Kim, ne zaman, hangi modelle, hangi izinle yaptı, satır olarak durur.
- **K8. Durdur her şeyi durdurur.** Ajanın başlattığı alt süreçler de ölür.

## 3. Ekranlar

**Görünüm "Clavent PC tasarımı" sayfasıdır, telefon ekranı PC'ye taşınmaz** (proje sahibi, 2 Ocak 2027). On bir ekranın yerleşimi, yazısı ve düğmeleri o sayfadan alınır. Telefondan yalnız renkler, yazı tipleri ve ajan çizimleri gelir.
Pencere üç sütundur: menü, sohbet, sahne. Sahne seçilen işe göre değişir.

| Ekran | Ne gösterir | Adım |
|---|---|---|
| Ekipler | Hazır ekipler, sahnede o ekibin ajanları, altında botlar | 13 |
| Kodu dağıt | İş üç parçaya ayrılır: yaz, test et, denetle. Her parçanın ajanı değişir | 6 |
| Sahne | Çalışan her ajan: modeli, yaptığı, kopyası, süresi, "Hepsini durdur" | 5 |
| Onay | Soran ajan bekler, ötekiler sürer. "Bir kez izin ver", "İzin verme" | 3 |
| Sonuç | Testler, değişen dosyalar, fark, denetim notu, "Ana koda al" | 6 |
| Yarıştır | Aynı iş üç modele, sonuçlar yan yana | 7 |
| Ekibini kur | Karışık ekip ya da aynı modelden birkaç ajan, yardımcı kuralı, kim kime iş verdi | 7 |
| Bot kur / Botlarım | Ad, görünüş, iş, model, saat, araçlar; dene, duraklat, kopyala | 11 |
| Model ekle | Kurulu ajan (9), adresle sağlayıcı ve yerel model (12), karar modeli (18) | 9, 12, 18 |
| Ekran kullanımı | Sahnede ajanın gördüğü pencere, yaptığı dokunuşlar, "Ben devralıyorum" ve "Durdur" (`docs/pc/ekran.png`) | 18 |
| Video masası | Görsel, anlatım ve müzik şeritleri, sahne sahne önizleme | 14 |
| Ayarlar | Dil, ekran kullanımı, karar modeli, Google anahtarı, FFmpeg, güvenilen klasörler, MCP sunucuları, beceriler | 19 |
| Hata ve katkı | Kahve ısmarla, Hata bildir, Düzelt ve PR gönder | 8 |

Menü: Ekipler, İşler, Botlarım, Modeller, Kayıt. Altında çalışan botlar, projeler, sol altta üç düğme ve telefonun durumu.
Renkler `app/.../crew/AgentFace.kt` içindeki `CrewInk` ve `ui/theme/Looks.kt` ile aynıdır. Yazılar `app/src/main/res/font/unbounded.ttf` ve `onest.ttf`. `[depo]`
Ajan çizimleri bizimdir. Hiçbir sağlayıcının logosu kullanılmaz.

## 4. Mimari

**PC'nin tamamı Blood'dur (proje sahibi, 2 Ocak 2027, [ADR-0137](docs/adr/0137-pc-blood.md)).** Aşağıda Kotlin ile yazılmış örnekler davranışı anlatır; kod `pc/` altındaki Blood paketleridir, `:guests` ve `:pc` adında Gradle modülü yoktur.

```
pc/guests  konuk ajan bağlayıcıları, kopyalar,
           izin kapısı, iş dağıtımı, kayıt     Blood, C yok
pc/app     pencere (Blood `pkg/ui`, ADR-0138)   Blood
:mcp      araç sözleşmesi, yerel MCP sunucusu  var, Android'siz
:brain    Blood köprüsü, model istemcisi       var, Android kitaplığı olarak derleniyor
```

### Neden `:engine` ile başlamıyoruz
`:engine`, `:brain` ve `:decision` kaynaklarında Android içe aktarması yok, ama üçü de `com.android.library` olarak derleniyor. Düz bir JVM modülü onlara bağlanamaz. Üstelik `:engine` → `:chat` → `:memory` ve `:budget` zincirini getirir. `[depo]`
Konuk ajanlar için bunların hiçbiri gerekmez. Bu yüzden ilk dokuz adım yalnız iki yeni modülle yürür ve telefonun koduna dokunmaz. Çekirdek, botlara sıra gelince ayrılır (adım 10).

| İhtiyaç | Depoda hazır olan | Not |
|---|---|---|
| Yerel MCP sunucusu | `mcp/.../mcp/McpHttpServer.kt`, `McpRequestHandler.kt`, `McpAuth.kt` | Ktor CIO, yalnız yerel adres |
| Araç sözleşmesi | `mcp/.../mcp/PhoneTool.kt`: `Risk`, `Effect`, `ToolResult` | Aynı sözcükler PC'de de kullanılır |
| Sağlayıcı tanımı | `mcp/.../engine/Providers.kt`: `ProviderSpec` | |
| Adresten ad ve biçim bulma | `engine/.../engine/ProviderDraft.kt` | Android'siz; 12. adımda `:mcp`ye taşınır |
| Bot motoru | `brain/.../BrainDesk.kt`, `ModelClient.kt`, `ToolShelf.kt`, `SentFiles.kt` | 10. adımdan sonra |
| Karar modeli | `decision/.../Decider.kt`, `SystemOneDecider.kt`, `ChatDecider.kt`, `DecisionQuestions.kt`, ADR-0037 | 18. adım. Android kitaplığı olarak derleniyor, `:chat` ve `:policy`ye bağlı |
| Yerel model | `brain/.../LanConnection.kt` | Ollama ve LM Studio, yalnız ev ağı |
| Kesin yasaklar | `policy/.../policy/Hardline.kt`, `Outbound.kt` | 10. adımda ortaklaşır |
| PR hazırlama ve kapıları | `apivault/.../github/Contribution.kt`, `ContributionTools.kt` | Zaten JVM modülü |
| Kahve adresi | `app/.../support/Coffee.kt` | Adres sabit, ADR-0118 |
| Bildirim metni | `app/.../ui/settings/FeedbackLogic.kt` | |
| PC ile telefon köprüsü | `scripts/clavent-bridge/server.mjs`, `transfer.mjs` | 15. adım |

### Veri
Her şey `%LOCALAPPDATA%\Clavent\` altında durur: `isler/`, `kopyalar/`, `botlar/`, `kayit/`, `ayar.json`. Anahtarlar bu klasöre yazılmaz (bölüm 12, karar 4).

### Ortak konuk sözleşmesi
Her bağlayıcı bu arayüzü doldurur. Pencere ve iş dağıtımı hangi ajanın konuştuğunu yalnız buradan bilir.

```kotlin
data class GuestModel(val id: String, val label: String)

data class GuestStart(
    val folder: Path,            // ajanın kendi kopyası
    val model: String?,          // null = programın kendi seçimi
    val brief: String,           // işin tamamı, tek başına anlaşılır
    val resume: String? = null,  // programın kendi oturum kimliği
)

sealed interface GuestEvent {
    data class Started(val session: String, val model: String) : GuestEvent
    data class Said(val text: String, val partial: Boolean) : GuestEvent
    data class Did(val tool: String, val summary: String) : GuestEvent
    data class Asks(val id: String, val tool: String, val summary: String, val detail: String) : GuestEvent
    data class Used(val inputTokens: Long, val outputTokens: Long, val costUsd: Double?) : GuestEvent
    data class Ended(val how: End, val text: String) : GuestEvent
    enum class End { DONE, STOPPED, FAILED, LIMIT, SIGNED_OUT }
}

interface Guest {
    val id: String
    suspend fun ready(): GuestReady              // kurulu mu, sürümü, giriş yapılmış mı
    suspend fun models(): List<GuestModel>
    fun open(start: GuestStart): GuestSession
}

interface GuestSession {
    val events: Flow<GuestEvent>
    suspend fun say(text: String)                // çalışan işe ek söz
    suspend fun answer(id: String, allow: Boolean, why: String = "")
    suspend fun stop()                           // süreç ağacıyla birlikte
}
```

Tanınmayan satır hata sayılmaz: ham hâli günlüğe yazılır, iş sürer. Programlar sık değişiyor.

## 5. Konuk ajanlar nasıl bağlanır

Hepsinde sıra aynıdır, fark yalnız konuşma biçimindedir:

1. **Bul.** Kurulu program aranır, sürümü okunur. Yoksa **Kur** düğmesi üreticinin kendi kurulum komutunu görünür bir pencerede çalıştırır (T3 Code da böyle yapıyor); komut düğmenin yanında yazar, Clavent dosya indirmez.
2. **Girişe bak.** Program söylüyorsa durumu sorulur. Giriş yoksa **Giriş yap** düğmesi programın kendi giriş komutunu görünür bir pencerede açar, kapanınca durum yeniden sorulur. Giriş dosyası okunmaz.
3. **Modelleri sor.** Liste programdan gelir.
4. **Aç ve işi ver.** Kendi kopyasında, seçilen modelle, izin soruları Clavent'in kartına bağlı.
5. **Dinle, durdur, sürdür.**
6. **Güncelle** (proje sahibi, 2 Ocak 2027). Yeni sürüm varsa Modeller'de programın altında ve menünün altında "Güncelle" düğmesi çıkar. Programın kendi komutu çalışır: `claude update`, `codex update`, `opencode upgrade`, `agy update`, `copilot --no-auto-update update`. O programla iş sürerken güncellenmez. Grok Build'in en yeni sürümü herkese açık bir sayfadan okunamadı, o yüzden onda düğme yok.

Üç konuşma biçimi vardır. Yeni bir CLI eklerken sırayla bakılır:

| Biçim | Kimde | Not |
|---|---|---|
| Programın kendi uygulama kapısı | Codex `app-server` | Onay, durdurma ve sürdürme en eksiksiz |
| Ortak dil ACP | Antigravity, Copilot, OpenCode, Grok Build ve [listedeki](https://agentclientprotocol.com/get-started/registry) ötekiler | Tek bağlayıcı, program başına yalnız açılış komutu |
| Ekransız kip ve JSON satırları | Claude Code `claude -p`, `grok -p --output-format streaming-json`, `agy -p` | İzin sorusu dışarı verilemiyorsa ajan yalnız okuyabilir ya da kendi kopyasında çalışır, kopya dışına izin almaz |

Her CLI küçük bir tanım satırıdır, kod değildir: ad, aranacak program, sürüm komutu, giriş komutu, konuşma biçimi, açılış argümanları, izin sorusu var mı. Kullanıcı listede olmayan bir CLI'ı da bu alanları doldurarak ekler.
ACP listesindeki bir kayıt her zaman üreticinin kendi programı olmayabilir; arada başka birinin paketi durabilir. Listeden paket indirilmez, kullanıcının kurduğu asıl program kullanılır. Claude Code ve Codex listeden değil, 5.1 ve 5.2'deki yoldan bağlanır.
**Aynı yol, aynı izin demek değildir.** Kendi planıyla başka bir uygulamadan kullanmaya her üreticinin kuralı ayrıdır. Bir CLI hazır listeye ancak üreticinin sayfası okununca girer, okunan sayfa ve tarih tanımına yazılır.

### 5.1 Claude Code

**İzin durumu.** Kullanıcı, değiştirilmemiş Claude Code'a kendi aboneliğiyle girip onu Clavent üzerinden kullanabilir. Anthropic'in sayfası bunu açıkça engellemediğini yazıyor ([kurallar](https://code.claude.com/docs/en/legal-and-compliance)). `[belge]`
Yasak olan başka şeydir: Clavent'in içinde "Claude ile giriş" sunmak, giriş bilgisini toplamak ya da planın isteklerini kendi motorumuzdan geçirmek.

**Yol.** Kurulu program alt süreç olarak açılır, satır satır JSON konuşulur ([CLI](https://code.claude.com/docs/en/cli-reference), [programla kullanım](https://code.claude.com/docs/en/headless)). `[belge]`

```
claude auth status
```
Çıkış kodu 0 ise giriş var. JSON'daki `authMethod` hangi yolla girildiğini söyler. Giriş yoksa Clavent yalnız "Claude Code'u aç ve giriş yap" der; `claude auth login` komutunu görünür bir terminalde kullanıcı çalıştırır.

```
claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages
  --session-id <uuid> --model opus --permission-mode default
  --permission-prompt-tool stdio
  --agents <is>\ajanlar.json
  --disallowedTools "Agent(Explore)" "Agent(Plan)" "Agent(general-purpose)"
```

- Çalışma klasörü, ajanın kendi kopyasıdır.
- Model: `haiku`, `sonnet`, `opus`, `fable` ya da tam ad.
- Sürdürme: aynı komut, `--session-id` yerine `--resume <uuid>`.
- Harcama sınırı istenirse `--max-budget-usd`. Tutar programın kendi tahminidir, fatura değildir.
- `--agents` dosya yolu olarak v2.1.281 ve sonrasını ister. Eskisinde JSON metni verilir.
- İlk satırlardaki `system/init` olayı modeli, araçları ve MCP sunucularını bildirir. `mcp_server_errors` doluysa izin kapısı açılmamıştır, iş başlatılmaz.

**Dikkat edilecek dört şey** `[belge]`
1. **`--bare` kullanma.** O kip abonelik girişini okumaz, API anahtarı ister; kancalar da çalışmaz. Sayfa, `--bare`in ileride `-p` için varsayılan olacağını yazıyor. 1. adımdaki sınama bu değişikliği yakalamalı: `authMethod` abonelik iken iş anahtar istemeye başlarsa Clavent durur ve nedenini söyler.
2. **Güven sorusu bizde.** `-p`, projenin kendi kancalarını ve `.mcp.json` sunucularını güven sormadan çalıştırır. Clavent yeni bir klasörde ilk işten önce "Bu klasöre güveniyor musun?" diye sorar, cevap yoksa oturum açmaz.
3. **İzin aracı yoksa iş reddedilir.** `default` kipte onay isteyen çağrı, cevap verecek araç yoksa geri çevrilir. Bu doğru yöndür, böyle kalsın.
4. **`bypassPermissions` hiçbir yerde sunulmaz.**

**İzin soruları** aynı satırlardan gelir, sunucu gerekmez. 2.1.358 ile denendi, üreticinin belgesinde yok:
```json
{"type":"control_request","request_id":"…","request":{"subtype":"can_use_tool","tool_name":"Write","input":{}}}
{"type":"control_response","response":{"subtype":"success","request_id":"…","response":{"behavior":"allow","updatedInput":{}}}}
{"type":"control_response","response":{"subtype":"success","request_id":"…","response":{"behavior":"deny","message":"…"}}}
```
`updatedInput` alanına gelen girdinin aynısı yazılır. `result` satırından sonra standart giriş kapatılır, program kendi çıkar.

**Giden mesaj satırı** (denendi)
```json
{"type":"user","message":{"role":"user","content":[{"type":"text","text":"..."}]}}
```

### 5.2 Codex

**İzin durumu.** ChatGPT planının açık kaynak ve kendi bilgisayarında çalışan uygulamalarda kullanımı için OpenAI'ın belgesi var. Ücretli ya da sunucudan verilen uygulama için başvuru formu istiyor ([belge](https://developers.openai.com/siwc/token-sharing-open-source)). Biz bu girişi kullanmıyoruz, kurulu Codex'i kendi girişiyle çalıştırıyoruz. `[belge]`

**Yol.** `codex app-server`, standart giriş ve çıkışta satır başına bir JSON ([belge](https://learn.chatgpt.com/docs/app-server)). `[belge]` Kurulu sürümün tam şeması:
```
codex app-server generate-json-schema --out <klasor>
```
Bağlayıcı bu şemaya göre yazılır ve sürüm numarası yanına not edilir. WebSocket yolu deneysel, kullanma.

| Sıra | Mesaj | İçerik |
|---|---|---|
| 1 | `initialize`, sonra `initialized` | `clientInfo`: `name: "clavent"`, `title`, `version` |
| 2 | `account/read` | Giriş var mı. Yoksa kullanıcı `codex login` çalıştırır |
| 3 | `model/list` | Modeller buradan gelir, listeyi elle yazma |
| 4 | `thread/start` ya da `thread/resume` | `cwd`, `model`, `approvalPolicy: "on-request"`, `sandbox: "workspace-write"` |
| 5 | `turn/start` | `threadId`, `input: [{type:"text", text}]` |
| 6 | Olaylar | `turn/diff/updated`, `thread/tokenUsage/updated`, `turn/completed` |
| 7 | Sunucudan soru | `item/commandExecution/requestApproval`, `item/fileChange/requestApproval`, `item/permissions/requestApproval` |
| 8 | `turn/steer`, `turn/interrupt` | Çalışırken söz ekleme, durdurma |

Komut ve dosya sorularının cevabı `accept`, `acceptForSession`, `decline` ya da `cancel`. `decline` işi sürdürür, `cancel` turu keser. "İzin verme" düğmesi `decline`dır. Bu adları ve 2, 4, 6, 7, 8. satırların alanlarını T3 Code'un ürettiği şemada gördüm. `[T3]`
Windows'ta Codex'in kendi korumalı alanı var: `windowsSandbox/readiness` ile hazır mı diye bak, değilse kurulumu kullanıcı onaylar. `danger-full-access` sunulmaz.

### 5.3 Ötekiler

Ortak dil ACP'dir ([belirtim](https://agentclientprotocol.com/protocol/v1/schema)): `initialize`, `session/new`, `session/prompt`, `session/cancel`; ajandan gelenler `session/update` ve `session/request_permission`. Sayfalarda v1 ve v2 birlikte duruyor; sürümü `initialize` cevabı belirler.

| Program | Açılış | Plan | Dikkat |
|---|---|---|---|
| Antigravity | `agy acp` `[T3]`, yedeği `agy -p` | Kişisel Google planı | Değiştirilmemiş programı ACP ile bir arayüze bağlamak serbest. Girişini başka yazılımda kullanmak yasak ([SSS](https://antigravity.google/docs/faq)) |
| GitHub Copilot | `copilot --acp --stdio` `[belge]` | GitHub girişi | Ön sürüm, değişebilir ([belge](https://docs.github.com/en/copilot/reference/acp-server), 2 Kasım kopyasını okudum) |
| Grok Build | `grok agent stdio` (ACP) `[belge]` | `grok` ya da `grok login` ile kendi girişi | [Belge](https://docs.grok.com/build/overview) başka uygulamaya bağlamayı anlatıyor, kullanım şartları okunmadı |
| OpenCode | `opencode acp`, 2.6.7 ile denendi | Bağlanan hesap | Kullanıcının ayarı klasör dışına sormadan yazmaya izin veriyorsa soru hiç gelmez. Clavent yalnız kendi açtığı oturumda `OPENCODE_CONFIG_CONTENT` ile "sor" der, kullanıcının dosyasına dokunmaz. "Hayır" denince program turu kendisi bitirir |
| Cursor, Kimi Code, Qwen Code, Mistral Vibe, Kiro, Amp ve ötekiler | ACP listesinde var | Bakılmadı | Kuralı okunmadan hazır listeye girmez; kullanıcı kendi ekleyebilir |

### 5.4 Windows'ta süreç açma

- `claude` ve `codex` kurulum biçimine göre `.exe` ya da `.cmd` olabilir. `.cmd` için önce asıl `.exe` aranır, çünkü `.cmd` üzerinden açılan programın alt süreçleri takip edilemeyebilir. T3 Code da bunun için ayrı kod taşıyor. `[T3]`
- Argümanlar liste olarak verilir, tek metin olarak birleştirilmez. Uzun metin argümana değil standart girişe yazılır.
- Giriş ve çıkış UTF-8'dir; Türkçe harfli klasör ve metinle sınanır.
- Standart hata ayrı okunur ve günlüğe gider. Okunmazsa program kilitlenebilir.
- Durdurma: önce programın kendi yolu (`turn/interrupt`, ACP `session/cancel`), 5 saniye sonra süreç ağacı; `ProcessHandle` yerine Windows iş nesnesi kullanılır: program ve açtığı her şey aynı işin içindedir.
- Clavent çökerse ajan ortada kalmaz: iş nesnesi kapanınca Windows içindekileri de kapatır.

## 6. Önce kullanıcının ajanları

Kullanıcı istediği kadar ajan kurar: sağlayıcı, model, iş tanımı, ad ve görünüş. Aynı modelden birkaç tane olabilir. Örnek: araştırma Haiku, kod Opus ya da Fable, zor hata Astra, tasarım Neon.

**Sıra Clavent'te uygulanır, modele bırakılmaz:**
1. Her konuk oturumuna yerel MCP sunucusundan `ajana_ver(is, tarif)` aracı verilir. `tarif` işi tek başına anlatır.
2. Clavent işi önce kullanıcının ajanlarıyla eşler. Uyanı yeni oturumda, kendi modeli ve kendi kopyasıyla açar. Claude'un verdiği iş böyle Codex'e de gidebilir.
3. Uyan yoksa kullanıcının kuralı işler: **yardımcı açılabilir**, **bana sor** ya da **karar ana ajanın**.
4. Hangi işin kime, neden gittiği Kayıt'a yazılır.

| Program | Ajan başına model | Programın kendi yardımcısını durdurma |
|---|---|---|
| Claude Code | Her ajan dosyasında `model` alanı | Zorlanır: `--disallowedTools "Agent(Explore)"` gibi kurallar ya da bütünüyle `Agent`. [Belge](https://code.claude.com/docs/en/sub-agents) |
| Codex | Ajan dosyasında `model` | Büyük ölçüde. Codex yardımcıyı yalnız istenince ya da proje talimatı varsa açıyor; aynı adlı ajan hazır olanın yerine geçiyor. Tek tek engelleme ayarı görmedim. [Belge](https://learn.chatgpt.com/docs/agent-configuration/subagents) |
| Antigravity | Alt ajanında yalnız genel seçim | Kancayla geri çevrilebiliyor. Belirli model için Clavent ayrı oturum açar |
| OpenCode | `saglayici/model` | `disabled: true` ve `subagent` izni. [Belge](https://opencode.ai/docs/agents/) |
| Kendi botlarımız | Evet | Kural bizim kodumuzda |

Hepsi `[belge]`, hiçbiri denenmedi. En sağlam yol, kullanıcının her ajanını **ayrı oturum** olarak açmaktır: model seçimi ve sıra o zaman programa bağlı kalmaz.

**Kullanıcının projesine dosya yazma.** `.claude/agents/` ya da `.codex/agents/` içine ajan dosyası konmaz; tanımlar komutla ya da oturumla verilir.

Modellerin 1 Ocak 2027 adları: Haiku 5.5, Sonnet 5.6, Opus 5.6, Fable 5.2; GPT-6 Luna, 6.1 Terra, 6.2 Sol, 6.3 Astra; Gemini Hydrogen, Helium, Carbon, Neon. Kodda sabit liste tutma, programdan sor.

## 7. Ayrı kopyalar

- Git projesinde her yazan ajan için: `git worktree add <kopya> -b clavent/<is>/<ajan> <baslangic>`. Kopyalar projenin içinde değil `%LOCALAPPDATA%\Clavent\kopyalar\` altında durur. Yol kısa tutulur, Windows yol sınırı sınanır.
- Kullanıcının kaydedilmemiş değişikliği varsa bunu söyler ve sorar; sessizce bırakmaz, sessizce de almaz.
- Yalnız okuyan ajan (denetçi) yazma izni almaz. Birleşik sonucu kendi okuma klasöründe görür, orada yazılan alınmaz (ADR-0139).
- **Ana koda al:** fark gösterilir, onaydan sonra ana dala değil kullanıcının açık dalına tek kayıt olarak alınır. Çakışma varsa durur ve gösterir. Uzak depoya gönderme ayrı bir onaydır.
- Silme: iş bitince kopya 1 gün durur. Alınmamış değişikliği olan kopya kendiliğinden silinmez.
- Git olmayan işte (video, sunum) her ajan işin ortak klasöründe yalnız kendi alt klasörüne yazar.

## 8. İzin kapısı

Kart dört şey söyler: kim soruyor, ne yapacak, nereye dokunur, asıl komut ya da dosya. Düğmeler "Bir kez izin ver" ve "İzin verme". "Bu işte hep" yalnız aynı ajan, aynı araç ve aynı klasör için sunulur.

- `mcp/.../PhoneTool.kt` içindeki `Risk` kullanılır. Kendi kopyasında okuma ve yazma sorulmaz; kopya dışı yazma, ağdan indirme, paket kurma, gönderme, silme ve para sorulur.
- `Hardline.kt` yasakları kartla da açılmaz.
- **Tam onay (proje sahibi, 2 Ocak 2027):** Ayarlar'dan açılır, kapalı gelir. Açıkken yalnız ödeme sorulur; yasaklar ve kapalı pencereler yine açılmaz (ADR-0147).
- Cevap tek kimliğe bağlıdır ve bir kez işler. Pencere ve telefon aynı anda cevaplarsa ilki geçer, öteki "cevaplandı" görür.
- Pencere kapanırsa ya da süre dolarsa cevap "hayır"dır ve ajan bunu öğrenir.
- MCP aracının kaç dakika bekleyebildiği programa göre değişir; 3. adımda 10 dakikalık bekleme sınanır. `[denenmedi]`
- Konuk programların izin kipleri birbirinden farklıdır. Hepsine aynı kuralı dayatamayız; Clavent yalnız kendisine sorulanı yönetir. Ekranda ajanın kipi açık yazar.

## 8a. Ajanlar bu bilgisayarı kullanır, karar modeli hızlandırır

Karar kaydı: [ADR-0136](docs/adr/0136-pc-kullanimi-ve-karar-modeli.md). Hiçbiri denenmedi. `[denenmedi]`

**Araçlar Clavent'indir.** Bütün ajanlar (CLI'lar ve botlar) ekranı yerel MCP sunucusundaki aynı araçlarla kullanır: pencereleri listele, pencereyi oku, dokun, yaz, kaydır, tuşa bas, birkaç adımı sırayla yap. Böylece izin, kayıt, durdurma ve devralma hepsinde aynıdır. Bir CLI'ın kendi ekran aracı varsa kapatılabiliyorsa kapatılır, kapatılamıyorsa ekranda yazılır.

1. **Önce ekransız yol.** Dosya, komut ya da programın kendi bağlantısı varken ekrana dokunulmaz.
2. **Önce öğe, sonra görüntü.** Pencere Windows'un erişilebilirlik bilgisiyle (UI Automation) okunur. Öğe bilgisi vermeyen pencerede görüntüye bakılır. Koordinata dokunmak son çaredir.
3. **Her adım taze okumaya bağlıdır.** Hedef yoksa ya da birden çoksa durur, tahmin etmez (ADR-0097 ile aynı).
4. **Ekran tektir.** Aynı anda bir ajan kullanır, ötekiler sıraya girer. Fare ya da klavyeye sen dokununca ajan durur ve sen "sürdür" diyene kadar beklemede kalır.
5. **İzin pencereye verilir.** Ajan hangi programı kullanacağını sorar. Gönderme, silme, satın alma ve kurma ayrıca sorulur.
6. **Hiç girilmeyenler.** Parola alanları, parola yöneticileri, banka ve finans pencereleri, yönetici izni (UAC) penceresi. Bunlar okunmaz, görüntüsü alınmaz, hiçbir modele gitmez.

**Karar modeli** küçük, hızlı ve ucuz bir modeldir. İş yapmaz, yalnız soruya olasılık ya da seçenek döndürür:

| Soru | Ne kazandırır |
|---|---|
| Bu iş için hangi öğeler gerekli? | Ana modele ekranın tamamı gitmez |
| Sayfa yükleniyor mu, üstünü bir pencere kapatıyor mu, giriş mi istiyor, hata mı var? | Boşuna okuma ve dokunma azalır |
| Tarif edilen düğme hangisi? | Ana modele yeniden sormadan dokunulur |
| Kayıtlı yollardan hangisi bu işi yapar? | Bilinen iş model turu harcamadan biter |
| Bu iş kullanıcının hangi ajanına uyar? (bölüm 6, 2. sıra) | Dağıtım hızlanır. Sıra ve izin yine kodda kalır |

- Kurallar ADR-0037'dekilerle aynıdır: cevap gelmezse bugünkü yol sürer, cevap yokluğu "hayır" sayılmaz, onayın yerine geçmez, modelin yazdığı metin ana modele ulaşmaz.
- Varsayılan kapalıdır. Kullanıcı System One uyumlu bir servis, herhangi bir sohbet modeli ya da yerel model seçer. Ekran yazısının seçilen servise gittiği açıkça yazılır. Yerel modelde bilgisayardan çıkmaz.
- CLI'ın kendi planı karar modeli olarak kullanılmaz; bu, girişi kendi motorumuza taşımak olurdu.
- Karar modeli olmadan da ekran kullanımı çalışır, yalnız daha yavaştır.

## 9. Ekipler ve video

Ekip bir veridir, kod değildir: parçalar, sıraları, her parçanın varsayılan ajanı ve çıktısı. Kullanıcı hepsini değiştirir.

Hazır ekipler: Video, Kod, Oyun, Uygulama tanıtımı, Araştırma, Eğitim sunumu, Gece nöbeti. Bunlar her kullanıcıya görünen başlangıçlardır; kimsenin adına iş başlatmaz.

Parça elden ele dosyayla geçer. Her çıktının yanında küçük bir kayıt durur: kim yaptı, hangi model, neyden üretti, parmak izi. Girdi değişmediyse parça yeniden üretilmez. Kararlar ve ölçüm ADR-0145'te, ekran `docs/pc/ekipler.png`.

| Video parçası | Kim | Yol | Bedel |
|---|---|---|---|
| Metin, sahne düzeni | Claude Code | Kurulu program. Claude görsel üretemez | Plandan |
| Görsel | Codex | Programın görsel aracı | ChatGPT planından, sınırı ortalama 3-5 kat hızlı tüketir; ücretsiz planda yok |
| Seslendirme | Windows'un kendi sesi ya da Gemini ses modeli | Windows sesi anahtarsız. Gemini için **Google API anahtarı** | Windows ücretsiz; Gemini'de ücretsiz katman, üstü kullandıkça |
| Müzik | Google Lyria | Aynı anahtar | Şarkı başına 0,08 ya da 0,10 dolar, ücretsiz katman yok |
| Birleştirme | Clavent | FFmpeg | Ücretsiz |

Fiyat ve sınırlar 1 Ocak 2027'de üreticilerin sayfalarından okundu, kod içine yazılmaz. HyperFrames kullanılmadı, FFmpeg yetti. Kararlar ve ölçüm ADR-0146'da, ekran `docs/pc/video.png`.
FFmpeg'i Clavent dağıtmaz, kurulu olanı kullanır ya da kullanıcıya kurdurur. Lisansı derlemesine göre değişir.

## 10. Botlar

Kullanıcı işi cümleyle anlatır, Clavent formu doldurur, kullanıcı düzeltir, bir kez dener, sonra kurar.

```kotlin
data class Bot(
    val id: String, val name: String, val look: Int, val job: String,
    val model: String,                 // sağlayıcı/model ya da konuk ajan
    val tools: Set<String>,            // kapalı başlar, kullanıcı açar
    val wake: Wake,                    // elle, saatle, olayla
    val paused: Boolean, val dailyLimitUsd: Double?,
)
```

- Bot, 10. adımdan sonra `:brain` içindeki `BrainDesk` üzerinde çalışır. Modeli konuk ajansa `:guests` oturumu açar.
- Hafızası kendi klasöründedir, öteki bot okumaz.
- PC kapalıyken bot çalışmaz. Açılınca kaçırdığını söyler, sormadan toplu çalıştırmaz.
- Kopyası verilirken anahtar, hafıza, klasör yolu ve kişisel bilgi çıkarılır. Gelen bot duraklatılmış ve araçları kapalı açılır.
- Grok Bot'tan farkı: bizimki kullanıcının bilgisayarında çalışır ve modelini kullanıcı seçer.

## 11. Yan düğmeler, telefon, lisans

**Üç düğme, sol altta, her ekranda**
- **Kahve ısmarla:** `Coffee.URL` tarayıcıda açılır. ADR-0118 aynen geçer: ödeme uygulamada değil, hiçbir özellik buna bağlı değil.
- **Hata bildir:** metni Clavent yazar, kullanıcı tamamını görür, sonra açık deponun `issues/new` sayfası başlık ve metinle açılır. Göndere kullanıcı basar. Görüntüyü kullanıcı ekler. Anahtar, sohbet, proje adı ve klasör yolu konmaz. Uzun metin adrese sığmaz; kısaltılır, tamamı panoya alınır.
- **Düzelt, PR gönder:** kullanıcının ekibi ayrı bir kopyada düzeltir, test eder, farkı gösterir. Kullanıcı "PR gönder" ya da "Bende kalsın" der. Gönderme `Contribution.kt` kapılarından geçer (en çok 12 dosya, 400 satır, kişisel bilgi ve anahtar denetimi) ve taslak PR açar. Birleştirme deponun sahibindedir.

**Telefon.** Bugünkü köprü iş ve rapor taşıyor, aynı teslimi iki kez yapmıyor. `[depo]` Buna üç şey eklenir: çalışan işlerin durumu, izin kartı ve cevabı, derlenen APK'yı telefonda açıp görüntüsünü geri alma. Ev dışında Tailscale; arada bizim sunucumuz yok. PC'deki ajanın telefon araçlarını kullanması [docs/computer.md](docs/computer.md) yolundadır, onay telefonda çıkar.

**Lisans ve şartlar**
- Clavent GPL-3.0. Konuk programlar ayrı süreçtir, koda katılmaz ve kurulum dosyasına konmaz.
- **Dağıtmadan önce, Claude Code.** Anthropic, ürününde Claude Code çalıştırandan ticari şartlarını kabul etmesini, programı değiştirmemesini, herkesin kendi hesabıyla girip kendi kullanımını ödemesini istiyor. "Claude Code çalıştırır" diye yazılabilir; adı ve logosu Clavent'in adında ya da logosunda olamaz. Kabul proje sahibinindir. `[belge]`
- **Açık nokta.** Kurallar sayfası değiştirilmemiş programa abonelikle girmeyi serbest bırakıyor. Ama programla kullanım sayfası `claude -p` yolunu "Agent SDK'nın komut satırı" diye anlatıyor, [Agent SDK sayfası](https://code.claude.com/docs/en/agent-sdk/overview) da başkalarına verilen ürünlerde API anahtarı istiyor. Kendi bilgisayarında kendi hesabınla geliştirmene engel görmedim. Herkese dağıtmadan önce bu yolu Anthropic'e yazılı sormak en sağlamı.
- `claude -p` bugün abonelik sınırından düşüyor. Anthropic bunu değiştirmeyi 2026 Haziran'ında duyurup durdurdu; yeniden gelebilir.

## 12. Proje sahibinin vereceği kararlar

| No | Karar | Önerim | Ne zaman |
|---|---|---|---|
| 1 | Önce hangi sistem | **Verildi:** Windows | 1. adımdan önce |
| 2 | Pencere kütüphanesi | **Verildi:** PC bütünüyle Blood, pencere `pkg/ui` (2 Ocak 2027, ADR-0137) | 4. adım |
| 3 | CI'da Windows makinesi | Başta yalnız `:guests:test` Linux'ta. Windows testi kendi PC'nde | 9. adım |
| 4 | Anahtarların yeri | Windows'un kendi kasası (DPAPI). Bunun için küçük bir kitaplık gerekebilir | 12. adım |
| 5 | Uyan ajan yoksa varsayılan | "Bana sor" | 7. adım |
| 6 | Program imzası | Dağıtmadan önce. İlk sürüm imzasız çıkar (proje sahibi, 2 Ocak 2027); Windows uyarır. Sonra ücretsiz imza için SignPath denenir | kapandı |
| 8 | Windows pencerelerini okuma yolu | Önce kitaplıksız: Windows'un kendi .NET bileşenini kullanan küçük bir yardımcı program. Yetmezse JNA, o zaman onay gerekir | 18. adım |
| 9 | Karar modeli hangi servisten | Yerel model ya da senin seçtiğin servis, varsayılan kapalı | 18. adım |
| 7 | Anthropic ticari şartları ve yazılı soru | Dağıtmadan önce oku, sor, kararını ver | 17. adım |

## 13. Yapım sırası

Her adım küçük bir PR'dır. "Geçer" satırı gerçekten koşmadan adım bitmiş sayılmaz.

**Sıra (proje sahibi, 2 Ocak 2027):** 1, 2, 3, **9**, 4, 5, 6, 7, 8, 10, 11, 12, **18**, 13, 14, **19**, **20**, 15, 16, **21**, 17. Bütün CLI'lar pencereden önce bağlanır. 9. adımın "Kurulu bir ajan ekle" ekranı pencereyle birlikte 5. adımda yapılır. Telefon ve PC sürümü hepsi bitince birlikte çıkar.
Testleri geçen PC adımlarını kodlayan ajan birleştirebilir (proje sahibi, 2 Ocak 2027). Bu izin yalnız bu depo ve bu plan içindir.

### Bölüm A. İki konuk, pencere yok

**1. Claude Code'a tek iş ver**
- `pc/guests`: `Talk` (konuşma), `Job` (süreç), `claude.blood`. Sahte program `pc/guests/fake/claude.py`.
- Testler: `bash pc/blood.sh guests test`. Elle deneme: `bash pc/blood.sh guests build -o <yol>/guests.exe`, sonra `guests claude|codex <klasor> <is> [model]`.
- **Geçer:** sahte programla testler yeşil (olay sırası, bozuk satır, yarıda ölme, Türkçe yazı, 1 MB'lık satır). Kendi bilgisayarında, geçici bir klasörde, kendi planınla bir soru cevap verir ve `system/init` içindeki model istediğin modeldir.

**2. Codex'i aynı sözleşmeye bağla**
- `codex.blood`: 5.2'deki sıra. Sahte program `fake/codex.py`.
- **Geçer:** aynı test kümesi iki bağlayıcıda da yeşil. Gerçek Codex bir soruyu cevaplar. `model/list` seninkileri gösterir.

**3. İzin kapısı**
- `Gate`: soru, tek kullanımlık kimlik, süre, cevap. İki programda da soru kendi satırlarından gelir, yerel sunucu yoktur.
- Klasör güveni sorusu.
- **Geçer:** iki gerçek programda da "hayır" denen dosya yazma gerçekleşmez, dosya diskte yoktur. 10 dakika bekleyen soru düşmez ya da düştüğünde sonuç "hayır"dır. Aynı cevap iki kez gelince ikincisi işlemez. Clavent kapanınca cevapsız soru izin sayılmaz.

### Bölüm B. Pencere ve kod masası

**4. Boş pencere**
- `pc/app`, Blood `pkg/ui`. Yerleşim "Clavent PC tasarımı" sayfasından alınır. Renk, yazı ve ajan çizimi telefondan taşınır.
- Üç sütun, menü, klavyeyle gezme, pencere boyu. 125 ve 150 ölçekte bak.
- **Geçer:** Pencere açılır, yazılar kesilmez, ekran resmi PR'a konur. Telefon derlemesi değişmeden geçer.

**5. Sahne ve sohbet**
- İki ajan aynı anda, ayrı satırda. Durum, süre, son iş, kullanım. Soru kartı. Hepsini durdur. Günlükten geri yükleme.
- **Geçer:** iki ajan aynı anda çalışır. Durdur'dan 10 saniye sonra Görev Yöneticisi'nde açtığımız süreç kalmaz. Pencere kapatılıp açılınca yarım iş görünür ve sürdürülebilir.

**6. Kodu dağıt ve sonuç**
- Ayrı kopyalar (bölüm 7), yaz, test et, denetle parçaları, fark ekranı, "Ana koda al".
- **Geçer:** küçük bir Marrow işi, asıl depoya gönderilmeden, baştan sona pencereden biter. İki ajan aynı dosyayı değiştirince çakışma gösterilir, hiçbir satır sessizce kaybolmaz.

**7. Ekibini kur, önce senin ajanların, yarıştır**
- Ajan kayıtları, `ajana_ver` aracı, üç kural, "kim kime verdi" listesi, aynı işi üç modele verme.
- **Geçer:** uyan ajan varken 20 denemenin 20'sinde iş ona gider, program kendi yardımcısını açmaz. Claude'un verdiği bir iş Codex'te biter. "Bana sor" kuralında uyan yoksa iş durur ve sorar.

**8. Üç yan düğme**
- **Geçer:** hata metninde bilerek konan sahte anahtar, e-posta ve klasör yolu çıkarılmıştır. PR yolu sahte GitHub ile denenir, gerçek PR açılmaz.

**9. Kendi CLI'ı olan ötekiler ve testler**
- `acp.blood` ve CLI tanım listesi (bölüm 5). Antigravity, Copilot, OpenCode ve Grok Build tanımları, "Kurulu bir ajan ekle" ekranı, `fake/acp.py`.
- Testler `.github/workflows/pc.yml` ile koşar. `DENEME.md` içine PC bölümü.
- **Geçer:** sende kurulu olan en az iki CLI daha, koda dokunmadan yalnız tanımla bağlanır ve 1. ile 3. adımın ölçütlerini geçer. Girişi olmayan programda Clavent anahtar ya da parola istemez, giriş komutunu gösterir. PR'da testler koşar, bilerek bozulan bir test kırmızı verir.

Bu noktada bütün CLI'larla kullanılabilir bir kod masası vardır. Botlar ve video bundan sonradır.

### Bölüm C. Kendi motorumuz

**10. Çekirdeği telefondan ayır**
- **Değişti (ADR-0137, ADR-0142):** PC Blood olduğu için b ve c yapılmaz. Motorun Blood paketleri Windows'ta doğrudan derlenir ve testleri geçer. Aşağısı eski plandır.
- a) `native/beyin/build.sh` bugün yalnız Linux ve Android üretir. `[depo]` Windows için `build-windows.ps1`: Blood 0.0.24'ün resmi Windows paketi, özet değeri sürümün `SHA256SUMS.txt` dosyasından; `beyin.dll` ve `clavent_brain.dll`. Blood'un Windows paketi "deneysel" işaretli. Senin PC'nde bu kitaplıklar zaten derlenmiş (DENEME.md), kullandığın komutları betiğe yaz.
- b) `:brain` düz JVM modülü olur. Android içe aktarması yok. Görev adı `testDebugUnitTest` yerine `test` olur: `.github/workflows/ci.yml`, `eval-smoke.yml`, `.github/derle.sh`, `DEVAM.md`, `DENEME.md` ve `scripts/verify-blood-tests.py` birlikte değişir.
- c) `:policy` içinde beş dosya Android'e bağlı: `ApprovalCenter`, `ApprovalGrantsStore`, `AppAccessStore`, `ApprovalHabits`, `DiagLog`. `:chat` içinde dört: `OpenCodeHistory`, `SourceChips`, `ChatModel` (yalnız dosya türü bulma), `ProcessTree`. PC'nin ilk ihtiyacı `Hardline` ve `Outbound`; yalnız onlar `:mcp`ye iner, paket adları aynı kalır. `:engine` ve `:chat` bölünmesi ayrı bir iştir, gerekmeden yapılmaz. Bu listeyi okuyarak çıkardım, derlemedim.
- **Geçer:** Windows'ta Blood testleri ve `BrainTest`, `BrainDeskTest` atlanmadan geçer. Telefonun bütün testleri ve APK derlemesi yeşildir.

**11. Botlar**
- Bölüm 10. Kurma, deneme, saat, olay, duraklatma, hafıza, kopya verme.
- 7 günlük deneme yapılmaz, geri bildirim kullananlardan gelir (proje sahibi, 2 Ocak 2027).
- **Geçer:** ileri sarılan sahte saatle bir haftalık işler saatinde ve birer kez çalışır. PC kapalıyken kaçan iş açılışta söylenir, iki kez çalışmaz. İzinsiz hiçbir şey göndermez. Kopyasında anahtar ve hafıza yoktur.

**12. Model ekle**
- `ProviderDraft` ve `ModelDiscovery` taşınır, anahtar kasası, yerel model. Bu adım yalnız CLI'ı olmayan sağlayıcılar içindir.
- **Geçer:** koda dokunmadan listede olmayan bir sağlayıcı ve bir yerel model eklenir, ikisi de aynı 10 küçük işi dener. Anahtar düz dosyada, günlükte ve hata metninde görünmez.

**18. Bilgisayarı kullanma ve karar modeli** (13. adımdan önce)
- Bölüm 8a. Ekran araçları MCP sunucusunda, devralma, pencere izni, yasak pencereler, "Ekran kullanımı" sahnesi.
- `:decision` düz JVM modülü olur: `:chat` ve `:policy` bağı ayrılır, telefon aynı kodu kullanmayı sürdürür.
- **Geçer:** en az iki farklı CLI, kendi deneme penceremizde ve Not Defteri'nde aynı 20 işi bitirir, yanlış pencereye dokunuş 0. Fare oynatılınca sıradaki dokunuş yapılmaz. Parola alanının içeriği hiçbir kayıtta ve istekte yoktur. Karar modeli kapalıyken her iş yine biter; açıkken aynı 20 işin süresi ve ana modele giden metin ölçülüp yazılır. Telefonun bütün testleri yeşildir.

### Bölüm D. Her türlü iş

**13. Ekipler**
- Ekip verisi, parça sırası, dosya elden ele, hazır yedi ekip, "Kendi ekibin".
- **Geçer:** araştırma ekibi aynı soruyu üç modele sorar, ayrılan yerleri kaynaklarıyla tek raporda gösterir. Bir parça başarısız olunca ötekiler korunur.

**14. Video masası**
- Şeritler, sahne önizlemesi, ücret sorusu, birleştirme.
- **Geçer:** 30 saniyelik Türkçe video baştan sona çıkar. Ücretli her parça önce tutarını sorar. Tek sahne değişince yalnız o sahne yeniden üretilir. Müzik reddedilince video müziksiz biter.

**19. Ayarlar, MCP ve beceriler** (14. adımdan sonra; proje sahibi, 2 Ocak 2027: planda unutulmuştu)
- "Ayarlar" sayfası: dil, ekran kullanımı, karar modeli, Google anahtarı, FFmpeg, güvenilen klasörler, verilerin yeri. Modeller sayfasındaki ayarlar buraya taşınır.
- MCP sunucusu Clavent'e bir kez eklenir (program ya da adres), her oturuma o çalışma için verilir; kullanıcının kendi CLI ayarına yazılmaz. Anahtarı kilitli dosyada durur. Açılıp kapanır, hangi ajanların kullanacağı seçilir.
- Beceri, `SKILL.md` taşıyan bir klasördür; Clavent'in kendi klasörüne kopyalanır. Her ajana adları ve ne işe yaradıkları söylenir, gereken okunur.
- **GitHub'dan ekleme:** beceri ya da MCP için bir GitHub adresi yapıştırılır. Clavent depoyu indirir, içindekileri (adı, ne yaptığı, çalıştıracağı komut) gösterir, onaydan sonra ekler. İndirilen hiçbir şey onaydan önce çalışmaz; eklenen sürüm sabit kalır, güncelleme ayrıca sorulur.
- **Ajandan isteme:** "şu beceriyi ekle", "GitHub için MCP kur" denince ajan Clavent'in `beceri_ekle` ve `mcp_ekle` araçlarını çağırır. Aynı kart çıkar, kullanıcı onaylamadan hiçbir şey eklenmez. Anahtar gerekiyorsa ajana söylenmez, kullanıcı panodan verir.
- **GitHub bağlantısı, tek giriş:** kullanıcı Ayarlar'da bir kez giriş yapar (GitHub'ın kendi programı `gh`, tarayıcıdan). Bütün ajanlar izin verilen depoları görür: listeleme, kod, konu, PR ve CI okuma. Okuma sorulmaz; konu, PR, yorum, gönderme ve birleştirme her seferinde kart ister. Anahtar ajana, kayda ve ekrana verilmez, isteği Clavent yapar. Hangi depoların görüneceği seçilir; "GitHub'dan proje aç" depoyu indirip işe başlatır. Çıkış tek düğmedir.
- CLI'ın içine kullanıcının kendi kurduğu MCP ve beceriler olduğu gibi kalır.
- **Geçer:** bir kez eklenen sunucunun aracını en az iki farklı CLI çağırır; kapatılınca çağıramaz. Bir kez eklenen beceriye iki CLI de uyar. GitHub adresinden ve ajana söyleyerek eklenir; kartta "hayır" denince diskte ve listede bir şey kalmaz. Anahtar düz dosyada, kayıtta ve komut satırında görünmez. Tek GitHub girişiyle iki farklı CLI aynı özel depoyu okur; seçilmeyen depoyu okuyamaz, kartta "hayır" denince GitHub'da bir şey değişmez. Kullanıcının CLI ayar dosyaları değişmez.

**20. Plan modu, PC'de ve telefonda** (19. adımdan sonra; proje sahibi, 2 Ocak 2027)
- Yazı kutusunun yanında "Önce plan yap" anahtarı: tek ajan, kodu dağıt, yarıştır, ekipler (video sahneleri dahil) ve botlarda aynı. Açıkken ajan yalnız okur ve sorar; dosya yazmaz, komut çalıştırmaz, para harcamaz.
- Ajan belirsiz yerleri tahmin etmez, seçenekli kısa sorular sorar. Sonra düzenlenebilir bir plan verir: adımlar, dokunacağı dosyalar, riskler, nasıl sınanacağı, aklına gelmeyebilecek şeyler (hata, geri alma, eski veri, boş ve uzun içerik, izin, ücret).
- Kullanıcı planı düzeltir, bir maddesini konuşur, onaylar ya da vazgeçer. Onaydan sonra iş plana göre yürür, adımlar sahnede işaretlenir; plandan sapınca ajan bunu söyler.
- Ekipte plan parçaları dağıtır: hangi adımı kim yapar, kim kimi bekler. Videoda plan sahne listesidir ve görsel yapılmadan önce onaylanır.
- Büyük işte kapalıysa Clavent bir kez "Önce planlayayım mı?" diye önerir, zorlamaz. Varsayılanı Ayarlar'dadır.
- Telefonda plan modu sohbetin "+" menüsünde var (`PlusSheet.kt`, `ChatSession.kt`). Önce yeni Blood motorunda gerçekten çalıştığı denenir, sonra ekiplere, video sahnelerine ve kodlamaya yayılır, görünür bir yere alınır.
- Telefonda aynı davranış kendi sohbet motorunda, aynı sözcüklerle ve tr + en metinle olur. Durdur, onay soruları ve Vadeli sınırı değişmez.
- **Geçer:** iki CLI ve telefonun motoru plan açıkken bir dosya yazma işini yalnız planlar, diskte değişiklik yoktur. Plan değiştirilip onaylanınca iş değişen plana uyar. Reddedilen plan hiçbir şey bırakmaz. Telefonun testleri yeşildir.

**15. Telefonu bağla**
- Köprüye durum, soru ve cevap; kareyle eşleşme; APK deneme.
- Ayarlar'da bağlı telefonlar listesi ve eşleşmeyi kaldırma.
- **Geçer:** telefondan verilen izin PC'de bir kez işler. Cevabın ortasında bağlantı kesilince iki kez işlemez. Eşleşmesi silinen telefon hiçbir şey göremez.
- **Yapıldı** (2 Ocak 2027, [ADR-0149](docs/adr/0149-telefondan-bilgisayar.md)). Köprü betiği yerine doğrudan şifreli bağlantı kuruldu; arada çalışan ikinci bir program kalmadı.

### Bölüm E. Dağıtım

**16. Dayanıklılık**
- 8 saatlik açık kalma, uyku ve uyanma, ağ kesilmesi, disk dolması, konuk programın güncellenmesi, girişin düşmesi.
- Öteki programlara bakınca eksik çıkanlar: pencere kapanınca saatin yanında çalışmaya devam, Windows ile başlama, bot varken bilgisayarı uyanık tutma, soru / bitti / hata bildirimleri, bağlantı denemesi ve tanı, eski kayıtların ne kadar saklanacağı, kullanım sınırlarının özeti.
- **Geçer:** hiçbirinde iş sessizce kaybolmaz, her biri Türkçe ve ne yapılacağını söyleyen bir satır verir.
- **Yazıldı** (2 Ocak 2027, [ADR-0150](docs/adr/0150-penceresiz-calisma-ve-denetim.md)). Son denemeye kalan: simge ve bildirimler gözle, gerçek uyku ve internet kesilmesi, 8 saat açık kalma.

**21. Ajan getirir** (proje sahibi, 2 Ocak 2027; [tasarım](docs/design/ajan-getirir/README.md))
- Eksik olan iş bekler, parça gelince kendiliğinden sürer (ADR-0151). Telefonda izin kartı (ADR-0152) ve iki tarafta ajanın
  kendi kartı (ADR-0153), ayar kartı (ADR-0154) ve kasa kartı (ADR-0155) yapıldı. Kalan: öteki bölümler. 17'den önce yapılır.
- **Geçer:** FFmpeg'siz pencerede video kartla bekler; kurulunca, arada kapansa da, yalnız birleştirme bir kez çalışır.

**22. Ajan mantığını sağlamlaştır** (Sol'ün incelemesi, 2 Ocak 2027; yalnız okudu, denemedi). 17'den önce bakılır, her madde önce kodda doğrulanır:
- "Bitti" ile "doğrulandı" ayrılsın: yazılan dosya ya da kayıt geri okunmadan doğrulandı denmesin; kanıt yoksa "doğrulanamadı".
- Tam onayda ödeme: bilinmeyen ödeme yolu da sorulsun (`pays`, bugün sabit bir listeye bakıyor). Tam onay tercihi değişmez.
- Aynı çağrı sonuçsuz yinelenirse iş duraklasın; ana ajan da harcama sınırına bağlansın.
- PC'de gönderme sırasında kapanan iş, sürmeden önce hedefe baksın.
- Plan modu yalnız salt okunur çalıştığı doğrulanan ajanlarda açılsın (ACP konuklarına bugün sınır gitmiyor).
- Sağlık ve para konuşması başka sağlayıcıdaki uzmana gitmesin.
- Küçük kabul seti: yanlış "bitti", çift işlem, dış içerikten komut, harcama; aynı işler tek ajanla ve ekiple karşılaştırılsın.

**17. Kurulum dosyası**
- Tek `.exe`, Java gerekmez; kurulum dosyasının aracı bu adımda seçilir. İmza, güncelleme, Ayarlar'da sürüm ve yenilikler, gizlilik metni, kararlar 6 ve 7. Sonra Mac ve Linux.
- **Clavent kendini günceller** (proje sahibi, 2 Ocak 2027). İlk yayımlanan `.exe` bunu içerir, yoksa kullananlar eski sürümde kalır.
  - Açılışta ve günde bir kez bu deponun GitHub sürümlerine bakar; yeni sürümü arka planda indirir.
  - İndirilen dosyanın SHA-256 özeti sürümdekiyle aynı değilse dosya silinir, kurulmaz. Yalnız bu depodan indirir.
  - Süren iş ya da bekleyen onay varken kurulmaz. Uygulama kapanınca ya da "Yeniden başlat" denince geçer; işler, ayarlar ve anahtarlar kalır.
  - Yeni sürüm açılmazsa bir önceki geri gelir.
  - Ayarlar'da sürüm, yenilikler ve otomatik güncellemeyi kapatma vardır.
  - Kabul: eski sürümden yeniye gerçek geçiş, bozuk indirme, yarıda kesilen indirme ve açılmayan sürüm denenir.
- Bütün adımlar bitince telefonun `.apk`'sı ile Windows'un `.exe`'si aynı GitHub sürümünde çıkar; Windows uyarısı sürüm notunda açıkça yazar. İmza sonradan: SignPath (koşulları o gün bakılır).
- En son, yayından hemen önce (proje sahibi, 2 Ocak 2027): README 2.0'a göre yenilenir (telefon ve Windows, gerçek görüntüler), ardından 30 saniyelik tanıtım videosu. Görüntülerde kişisel veri olmaz.
- **Geçer:** hiç geliştirme aracı olmayan temiz bir Windows'ta kurulur, kurulu Claude Code ya da Codex'i bulur, ilk işi bitirir, kaldırınca programı siler ve kullanıcının işlerini sorar.

## 14. Kabul tablosu

[KAPSAM.md](KAPSAM.md) düzenindedir. Bir satır, kanıtı koşmadan "kanıtlı" olmaz.

| No | İş | Kanıt | Durum |
|---|---|---|---|
| P1 | Kendi CLI'ı olan ajanlar aynı sözleşmeyle, kendi girişleriyle çalışır | Bağlayıcı testleri, gerçek Claude Code, Codex ve iki CLI daha ile birer iş | yok |
| P2 | "İzin verme" gerçekten durdurur | Diskte dosya yok: Claude Code 2.1.358 ve OpenCode 2.6.7 (2 Ocak 2027). Codex 0.180.0 | kanıtlı |
| P3 | Durdur alt süreçleri de bitirir | `pc/guests` testleri; pencerede "Hepsini durdur"dan 9 saniye sonra ve pencere kapanınca süreç yok (sahte programla) | kanıtlı |
| P4 | Her yazan ajan ayrı kopyada | `copies_tests.blood` ve `code_tests.blood` gerçek git ile; pencerede sahte ajanlarla baştan sona, çakışma dahil | kanıtlı; gerçek Claude ve Codex ile küçük bir iş bitti, Marrow işi denenmedi |
| P5 | İş önce kullanıcının ajanına gider | Gerçek Claude Haiku ile 20 / 20, kendi yardımcısı 0 (2 Ocak 2027); eşleme `team_tests.blood` | kanıtlı |
| P6 | Her ajana ayrı model, aynı modelden birkaç ajan | Gerçek oturumlarda `claude-haiku-5-5` ve `gpt-6.3-astra`; kopyalama testi | kanıtlı |
| P7 | Pencere kapanınca iş kaybolmaz | Pencere öldürüldü, açılınca "Yarım kaldı", "Sürdür" aynı oturumu açtı (sahte programla) | kısmen, gerçek programla denenmedi |
| P8 | Üç yan düğme, kişisel bilgi çıkmaz | `gift_tests.blood` ve `give_tests.blood`: sahte anahtar, e-posta ve yol çıkıyor; sahte GitHub ile istekten taslağa | kanıtlı; gerçek GitHub'a gönderilmedi |
| P9 | Beyin Windows'ta, telefon bozulmadan | Blood motorunun 50 testi Windows'ta geçti; telefon kodu değişmedi (ADR-0142) | kanıtlı |
| P10 | Botlar saatinde ve bir kez çalışır | `bots_tests.blood`: sahte saatle bir hafta; pencerede gerçek Claude Haiku ile saatinde çalışma ve hafıza (2 Ocak 2027) | kanıtlı |
| P11 | Listede olmayan model koda dokunmadan eklenir | Gerçek OpenCode ve sahte iki servis (anahtarlı, anahtarsız): 10 / 10 ve 10 / 10; anahtar dosyada, çıktıda ve kayıtta yok (2 Ocak 2027) | kanıtlı; gerçek bir ücretli servis ve Ollama ile denenmedi |
| P12 | 30 saniyelik video, ücret önce sorulur | Gerçek Claude Haiku ve Codex: 30,02 sn'lik sesli film; tek cümle değişince yalnız o sahne yenilendi. Ücret kartı ve müziği reddetme sahte Google ile (2 Ocak 2027) | kanıtlı; gerçek Google anahtarıyla ses ve müzik denenmedi |
| P13 | Telefondan izin bir kez işler | `phones_tests`, `PcDeskTest`; pencere ve öykünücüyle 40 iş, 80 çift cevap (2 Ocak 2027) | kanıtlı |
| P14 | Temiz Windows'a kurulur | Kurulum denemesi | yok |
| P15 | Ajanlar bilgisayarı kullanır, kullanıcı devralınca durur | Claude Haiku ve Codex ile aynı 20 iş; yanlış pencereye dokunuş 0, parola sızması 0. Ayrı bir süreç fareyi oynatınca sıradaki dokunuş yapılmadı (2 Ocak 2027) | kanıtlı; Codex iki Not Defteri işini ilk turda kendi komutuyla denediği için bitiremedi, yönerge eklendikten sonra bitirdi |
| P16 | Karar modeli ana modele giden yazıyı azaltır, yokluğu işi bozmaz | 120 fazladan düğmeli pencerede aynı 20 iş, Claude Haiku. Açık: 20 / 20, 279 sn, 110.140 karakter. Kapalı: 20 / 20, 218 sn, 122.269 karakter | kısmen: yazı %10 azaldı ama bu bilgisayardaki 4B yerel modelle iş **yavaşladı**. Varsayılan kapalı kalır |
| P17 | Ekip aynı soruyu üç modele sorar, düşen parça ötekileri bozmaz | Gerçek Claude Haiku, Codex ve OpenCode: dört parça bitti, ayrılan yerler kaynaklı; ikinci parça bozukken rapor yine yazıldı ve eksiği söyledi (2 Ocak 2027) | kanıtlı; üç hazır ekip gerçek ajanla koşmadı |
| P18 | Bir kez eklenen araç, beceri ve GitHub girişi bütün ajanlarda çalışır | Gerçek Claude Haiku, Codex ve OpenCode aynı aracı çağırdı, aynı beceriye uydu, GitHub'dan beceri ekledi; Claude ve Codex açık özel depoyu okudu, seçilmeyeni okuyamadı; "İzin verme" GitHub'da bir şey değiştirmedi (2 Ocak 2027) | kanıtlı; GitHub'a gerçek gönderme denenmedi |
| P19 | Tam onayda yalnız ödeme sorulur | `extras_tests.blood`; gerçek üç ajan kartsız bitirdi | kanıtlı |
| P20 | Plan onaylanmadan hiçbir şey değişmez, onaylanan plana uyulur | Gerçek Claude Haiku ve Codex planladı, klasör boş kaldı; onaylanan üç adım işaretlendi, vazgeçilen iz bırakmadı. Bölme, yarış, ekip, bot ve düzeltilen plan `plan_tests.blood`; telefon `BrainChatTest` (2 Ocak 2027) | kanıtlı; telefonda cihaz denemesi yok |

## 15. Buradan başla

```powershell
git switch main
git pull
git switch -c pc/1-claude-code
claude --version
claude auth status
codex --version
```

Sonra kodlayan ajana şunu ver:

> PLAN-PC.md dosyasını baştan sona oku. Yalnız 1. adımı yap. Telefon modüllerine dokunma. Önce sahte programı ve testleri yaz, sonra ClaudeGuest'i. Gerçek Claude Code ile denemeyi bana bırak. Bitince koşan testlerin çıktısını göster ve PR'ı taslak aç.
