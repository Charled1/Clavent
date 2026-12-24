# sec2 / ADR-0065 denetimi

**Tarih:** 2026-12-14 · **Dal:** `feat/sec2-adr0065` · **Kaynak:** `docs/adr/0065-ask-card-and-phone-mcp-binding.md`
(F2/F5/F6 + AutoPolicy inversiyonu). Kodda `sec2` araması yalnız `ROADMAP.md:22`'yi bulur;
kod/testlerde `sec2` işareti yoktur (ADR referansları `ADR-0065`/`F2`/`F5`/`F6` olarak geçer).

Sonradan gelen değişiklikler bu tabloda "amended" diye işaretlidir: ADR-0064'ün 2026-12-13
değişikliği (tam onayda yalnız para + UserOnly kart gösterir; kayıtlı "her zaman sor" tam onayda
susturulabilir) ve ADR-0067 (api_service_*/provider_assign_role → CARD_REQUIRED). ADR-0065'in
port tercihi ADR-0072 ile değişti.

| Gereksinim (ADR-0065) | Kod yeri | Test | Durum |
|---|---|---|---|
| Ask: READ dışı her araç `Approvals`'a sorar | `policy/PolicyEngine.kt` `check` (risk != READ → `approvals.ask`) | `app/.../PolicyEngineTest.kt` write asks / read never asks | OK |
| Ask'te kart çıkar | `policy/ApprovalCenter.kt` `ask` → `awaitCard`; `mcp/.../TaskCalls.kt` `verdict` ASK (auto/full kapalı) | `app/.../ApprovalUxTest.kt` askModeAlwaysAskStillCards; `McpHandlerApprovalNoteTest` | OK |
| Autonomous'ta yalnız `AUTO_OK` sessiz geçer | `mcp/.../AutoPolicy.kt` `approves`; `TaskCalls.verdict`; `policy/GrantLadder.kt` | `policy/.../AutoPolicyTest.kt`, `TaskCallsTest.kt`, `GrantLadderTest.kt` | OK |
| Tam onayda kart yoktur | `GrantLadder` fullEffective; `AutoPolicy.approves(full)` | `ApprovalUxTest` fullApprovalSilences*; `GrantLadderTest` | OK (amended: para/UserOnly yine kart, ADR-0064 2026-12-13) |
| Per-app "Her zaman sor" koşulsuz kart | `PolicyEngine` AlwaysAsk işareti; `ApprovalCenter.mustAsk`; `GrantLadder` mustAsk→CARD | `app/.../PolicyEngineAccessTest.kt` stored ask; `ApprovalUxTest` askModeAlwaysAskStillCards | OK (amended: tam onayda kart yok, ADR-0064; görev grant'i AlwaysAsk'i cevaplayabilir — `mustAsk` kodu belgeli) |
| Görev çağrıları allow-list'ten geçer | `TaskCalls.verdict` grant dalı; `Grant.allows` | `TaskCallsTest` liveTaskGrantDecides*; `app/.../McpTaskTokenTest.kt` | OK |
| 10 dk "sorma" penceresi kalır | `policy/ApprovalQuiet.kt` WINDOW_MS; `ApprovalCenter.resolve` quietAfter, `quietSkips` | `app/.../ApprovalQuietTest.kt` | OK |
| AutoPolicy pozitif liste: AUTO_OK + CARD_REQUIRED, eski NEVER_AUTO sekizlisi aynı | `AutoPolicy.kt` AUTO_OK/CARD_REQUIRED | `AutoPolicyTest` disjoint/card-required + **yeni pin** (bu denetim): eski sekizlinin tam üyeliği | OK (eksik pin eklendi) |
| `approves()` Autonomous'ta yalnız AUTO_OK; sınıfsız araç sorar | `AutoPolicy.approves` (`tool in AUTO_OK`) | `AutoPolicyTest` unclassified tool | OK |
| Mevcut araçların Autonomous davranışı korunur | CARD_REQUIRED eski sekizlisi korundu | **yeni pin** testi (yukarıda) | OK (pin eklendi) |
| Registry geneli test: kaynak taraması + canlı `tools/list` her aracı sınıflı zorlar | `app/.../ToolRegistryClassificationTest.kt` | aynı test (scan + live registry) + **yeni extras spot-pinleri** (budget/connector/miniapp/task/workspace/health/memory) | PARTIAL: canlı yarı yalnız varsayılan registry; extras yalnız regex taramasıyla kapsanır. Spot-pinler taramanın extras fabrikalarına ulaştığını sabitler; tarama deseni kaçırırsa yeni araç (varsayılan registry dışında) sessizce sınıfsız kalabilir |
| Sonradan eklenen kapasiteliler CARD_REQUIRED: miniapp_install, miniapp_rollback, connector_save | `AutoPolicy.kt` CARD_REQUIRED | **yeni pin** testi (bu denetim) | OK (pin eklendi) |
| Bind-first: istenen port BindRetry ile, doluysa ephemeral, `boundPort` raporlar | `mcp/.../McpHttpServer.kt` start/bindRequested/bindEphemeral; `BindRetry.kt` | `mcp/.../McpHttpServerBindTest.kt`; `app/.../McpHttpServerTest.kt` busy fallback | OK |
| Sabit port yok (ROADMAP b) | `McpHttpServer` varsayılanı 0 (ephemeral); `DEFAULT_PORT` ve `AppLayerPatch.defaultPhoneMcpUrl()` kaldırıldı (ADR-0072) | `:mcp` McpHttpServerBindTest default ephemeral + 401/202; `:engine` PhoneMcpPortConfigTest | OK (GAP idi, düzeltildi) |
| KeepAliveService bound portu `files/phone-mcp.port`'a yazar, bind olmazsa siler | `app/.../keepalive/KeepAliveService.kt` bindPhoneMcp + onDestroy clear | **yeni** `app/.../PhoneMcpBindPortFileTest.kt`; `mcp/.../PhoneMcpEndpointTest.kt` port-file testleri | OK (kablolama testi eksikti, eklendi) |
| EngineLaunch HMAC probe; token asla gönderilmez; yalnız doğrulanmış porta URL+token; hata diag log | `engine/.../EngineLaunch.kt` awaitVerified + urlFor(verified) + token koşulu; `PhoneMcpEndpoint.probe` | `PhoneMcpEndpointTest` decide/proof/squatter + **yeni** token-never-sent capture; `app/.../EngineEnvTest.kt` noPhoneToken; `AppLayerPatchTest` noPhoneUrl | OK |
| Motor config'i gerçek portu alır (chat + task aynı prepare) | `EngineLaunch.prepare` → `AppLayerPatch.render(urlFor(verified))`; `TaskEngineLauncher` aynı prepare | `:engine` PhoneMcpPortConfigTest; `AppLayerPatchTest` (app) | OK |
| Token'sız/yanlış token reddi | `McpHttpServer` bearer MessageDigest.isEqual; görev tokenı `TaskCalls.grantFor` | `McpHttpServerTest` rejects missing/wrong; yeni `:mcp` default-server testi; `McpTaskTokenTest` | OK |
| F6: OrionRecognitionService exported + BIND_RECOGNITION_SERVICE | `voice/src/main/AndroidManifest.xml` | `app/.../AssistantManifestTest.kt` recognition permission | OK |
| Sonuç: requestApproval'lı WRITE ikinci kartı görebilir (kabul edilmiş maliyet) | `PolicyEngine.context.requestApproval` → `approvals.request` | `McpHandlerApprovalNoteTest`; `McpHandlerUnknownTest` | OK (tasarım kararı) |
| Sonuç: PhoneTool/ToolResult değişmez, PolicyEngine.check imzası aynı | Arayüzler bu dilimde dokunulmadı (diff incelemesi) | — | OK |
| Port ile token birlikte loglanmaz | EngineLaunch mesajı yalnız port+son hata; bindPhoneMcp yalnız bound port; probe logError yalnız durum/proof | Kod incelemesi + yeni wire-capture testi | OK |
| 8765 doluysa motor ephemeral'dan konuşur, PC reverse o portta çalışmaz | ADR-0072: üretim zaten ephemeral; PC akışı dinamik keşfe geçti (`docs/computer.md`) | ADR-0072 testleri | OK (amended, ADR-0072) |

## Bu denetimde kapatılanlar

1. **GAP — sabit üretim portu (ROADMAP b):** `McpHttpServer` varsayılanı 8765 idi. Varsayılan 0
   (OS ephemeral) oldu; `DEFAULT_PORT` sabiti ve ölü `defaultPhoneMcpUrl()` kaldırıldı; ayar
   ekranları ve bildirim artık sabit port göstermiyor (ayar kartları port dosyasındaki gerçek
   portu okur). ADR-0072. Kırmızı→yeşil: `:mcp` default-bind testi, `:engine` port-config testi.
2. **PARTIAL — eksik pinler:** eski NEVER_AUTO sekizlisi ve miniapp/connector üçlüsünün
   CARD_REQUIRED üyeliği hiçbir testle sabitlenmemişti (genel disjoint testi yer değiştirmede
   yeşil kalırdı). İsimli pin testleri eklendi.
3. **PARTIAL — port dosyası kablolaması:** `bindPhoneMcp` yazma/silme davranışı test edilmiyordu.
   Davranış testi eklendi (`bindPhoneMcp` internal yapıldı; arayüz değişikliği yok).
4. **PARTIAL — probe'un token göndermediği:** Teldeki istek yakalanarak sabitlendi.

## Kalan PARTIAL

- Registry taraması regex-tabanlı: yeni bir araç tanım biçimi dört desenden hiçbirine uymaz ve
  varsayılan registry dışında (extras) tanımlanırsa, canlı `tools/list` yarısı da onu görmez.
  Spot-pinler mevcut extras fabrikalarını korur ama yeni fabrikayı kaçırabilir. Fail-closed
  varsayılan (sınıfsız araç Autonomous'ta sorar) zararı kartla sınırlar; tam kapatma canlı
  extras'lı registry testini ister — bu, KeepAlive kablolamasının tamamını testte kurmayı
  gerektirir; ayrı iş olarak bırakıldı (arayüz değişikliği değil, test altyapısı işi).

## Port 8765'in geçtiği yerler (denetim anı)

- Kod: `McpHttpServer.DEFAULT_PORT` (kaldırıldı), `AppLayerPatch.defaultPhoneMcpUrl()` (kaldırıldı;
  port parametreli `phoneMcpUrl(port)` geldi), ayar kartları + keepalive bildirimi (gerçek porta
  çevrildi), `KeepAliveService` kurulumu (portsuz → ephemeral).
- Testler: örnek/port fixture değerleri olarak kalır (`PhoneMcpEndpointTest`, `StatusToolsTest`
  8765 fixture, `AppLayerPatchTest` örnek URL) — bunlar üretim portu değildir.
- Engine JS (`engine/`): sabit port yok; URL app-layer patch'ten gelir. `engine/test/read-retry`
  içindeki `127.0.0.1:8765` yalnız hata metni örneğidir.
- Dokümanlar: `docs/computer.md` dinamik keşfe çevrildi. `PLAN.md`, `docs/p0-poc.md`, `scripts/oc-spike-*`
  tarihî kayıtlardır, değiştirilmedi.

## Çalıştırılan doğrulama

- Kırmızı önce: yeni `:mcp` default-bind testi ve `:engine` PhoneMcpPortConfigTest, düzeltme
  öncesi 8765'e bağlandığı için düştü; düzeltme sonrası yeşil.
- `:mcp:test` tam koşu yeşil (ilk baz koşuda ilgisiz `LocalMcpProbeTest` bir kez UNREACHABLE ile
  düştü; değişiklik öncesi bazda da aynıydı, sonraki tam koşuda yeşil).
- `:policy` AutoPolicyTest/TaskCallsTest/GrantLadderTest/WorkModePolicyTest yeşil.
- `:app` ilgili 12 sınıf yeşil (PolicyEngine, PolicyEngineAccess, ApprovalQuiet, ApprovalUx,
  AssistantManifest, McpHttpServer, McpTaskToken, ToolRegistryClassification,
  EnginePhoneToolsRecovery, AppLayerPatch, EngineEnv, PhoneMcpBindPortFile).
- `SettingsStitch2ScreenshotTest`: settings-mcp görüntüsü yeni metinle yeniden kaydedildi,
  önbelleksiz verify koşusunda yeşil.
- `node --test engine/test/`: 220/220 (engine stage build'i sonrası).
- Lint: `:mcp`, `:policy`, `:engine`, `:app` için `runKtlintCheckOverMainSourceSet` +
  `ktlintTestSourceSetCheck` + `detekt` (`--no-build-cache`) yeşil.
- Cihazda doğrulanmalı: gerçek cihazda açılışta ephemeral port, motorun phone araçlarını
  bulması, Ayarlar kartında gerçek portun görünmesi ve `adb reverse` akışı (aşağıda).
