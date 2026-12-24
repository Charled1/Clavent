# Güncelleme güvenliği — otomatik testler ve cihaz kontrol listesi

Uygulama yerinde güncellenir (`adb install -r`): kullanıcının dosyaları korunur. Bu belge, bir önceki
sürüme ait verinin yeni sürümde aynen yaşadığını kanıtlayan otomatik testleri ve cihazda elle bakılması
gerekenleri listeler. CLAUDE.md kural 10 (Room şema değişikliği = migration + migration testi) bu listenin
parçasıdır.

## Otomatik kapsananlar

### Room (`@Database` üç sınıf: Budget v5, Memory v3, Health v2)

- Adım adım göçler (instrumented, `MigrationTestHelper`): `BudgetMigrationTest` 1→2, 2→3, 3→4, 4→5;
  `MemoryMigrationTest` 1→2, 2→3; `HealthMigrationTest` 1→2 (`app/src/androidTest/...`).
- Tam zincir (yeni): her başlangıç sürümünden güncel sürüme tek açılış —
  `BudgetMigrationTest.everyStartingVersionReachesV5WithAmountsMultipliedExactlyOnce` (v1–v4 → v5, tutarlar
  kuruşa tam bir kez çevrilir), `MemoryMigrationTest.everyStartingVersionReachesV3` (v1 ve v2 → v3).
  Health'te tek adım zaten tam zincir.
- Şema varlığı (yeni, unit test): `UpdateSafetyTest.everyRoomVersionHasAnExportedSchemaAndNoVersionIsSkipped`
  her DB için `1.json..current.json` dosyalarının eksiksiz varlığını, her dosyada doğru `version` ve bir
  `identityHash` bulunduğunu doğrular. `backupCatalogSchemaVersionsMatchTheRoomVersions` ayrıca
  `BackupCatalog.SCHEMA_*` sabitlerinin Room sürümleriyle aynı kaldığını denetler.
- Not: Budget v4→v5 veri-only bir göçtür (tablo değişmez, tutarlar ×100). Bu yüzden `4.json` ile `5.json`
  aynı `identityHash`'e sahiptir; aynı hash görmek hata değildir.
- `futures.db` Room değildir: `SQLiteOpenHelper` ile `DB_VERSION = 1` (`SqliteFuturesStore`). Şema
  değişirse `onUpgrade` davranışı da migration testine bağlanmalıdır.

**Room sürümü artırırken:** sürümü yükselt, migration'ı yaz, adım testini ekle, tam-zincir testini ve şema
testindeki güncel sürümü güncelle, `BackupCatalog.SCHEMA_*` sabitini aynı sayıya çek. Şema dosyası
unutulursa şema varlığı testi kırmızı olur.

### SharedPreferences / JSON değerleri

- `UpdateSafetyTest` (yeni): eski build'lerin yazdığı `workMode`, `theme`, `narration`, `readVoice`,
  `privilegedBackend` değerleri aynen okunur; artık tanınmayan değerler ("FULL_APPROVAL", "AMOLED",
  "PIPER_V2"…) çökmeden güvenli varsayılana düşer (örn. `workMode` → `ASK`). Eski `engine` seçimi
  (`claude`/`opencode`) tek seferlik DSH göçüyle yeniden yazılır (ayrıca `EngineSelectionTest`).
- Karar modeli JSON'u: eksik alanlı eski JSON yeni alanlara varsayılanlarıyla dolar, bilinmeyen alanlar
  görmezden gelinir, bozuk JSON / bilinmeyen enum değeri modeli kapalı varsayılana düşürür
  (`UpdateSafetyTest`, `DecisionPersistenceTest`).
- `fullApproval` (`approvals` prefs): `FullApprovalPersistenceTest` (yeni, Robolectric) saklı `true`'nun
  yeniden başlatmada hâlâ açık olduğunu, `false` yazmanın kalıcı olduğunu ve anahtar yoksa kapalı geldiğini.
- Onay hibeleri: `ApprovalGrantsLegacyTest` (`:policy`, yeni) — `contacted`/`sends` alanlarından önce
  yazılmış kayıt hâlâ çözülür; bozuk JSON, bilinmeyen `span` veya eksik zorunlu alan tüm kitabı
  fail-closed boş listeye düşürür, çökertmez. Eski prefs kopyasının dosyaya göçü `ApprovalGrantsStore`'dadır.
- API kasası: `LegacyVaultStoreTest` (`:apivault`, yeni) — `limits`/`response`/`schema` alanları
  yazılmadan önceki tanım JSON'u varsayılanlarla okunur; içine `apiKey` kaçırılmış tanım reddedilir
  (fail-closed, çökme yok); bozuk kullanım sayaçları (metin sayaç, bilinmeyen durum) temiz sıfır/null
  okunur. Kasanın normal davranış testleri `VaultStoreTest`'tedir.

### Motor (DSH) kurulumu

Motor kimliği app `versionCode` değil, `engine.sha256` dosyasının ilk 16 hanesidir
(`engine/<sha16>/`, `.installed` işareti). `EngineInstallerTest` (mevcut) + `EngineUpgradeTest` (yeni):

- Yeni engine build'i (yeni sha) yeni dizine açılır, eski build dizini ancak yenisi yerindeyken silinir.
- Kullanıcı verisi motor dizinlerinin dışında yaşar (`dsh-home/`, `home/` — oturumlar, beceriler, yapı);
  yükseltmede bu köklerin byte'ları aynen kalır.
- Engine zip'i değişmeyen app-only güncellemede zip hiç açılmaz (kurulum işaretliyse güvenilir).

### Yedek (ORIONBK1 / ORIONBK2 / CLAVENT3)

- `PortableBackupTest.oldFormatBackupStillRestores`: format-1 manifest + ORIONBK1 konteyner (eski
  build'in yazdığı biçim) güncel şemayla geri yüklenir.
- `PortableBackupTest.oldFormatBackupWithAnOlderDatabaseSchemaStillRestores` (yeni): manifest şeması
  güncelden eski bir ORIONBK1 yedeği (örn. health v1) de kabul edilir ve aynen yazılır; göç, dosya
  açılışında Room migration'larıyla yapılır. Şeması uygulamadan yeni yedek `NEWER_SCHEMA` ile reddedilir
  (`BackupValidator`).
- Konteyner dönüşümü: `BackupCryptoTest.newContainerCarriesTheV3MagicAndOldOnesStillOpen` (CLAVENT3 yazar,
  ORIONBK1 ve ORIONBK2 hâlâ açılır).

### Koşu komutları (hedefli; filtresiz suite koşulmaz)

```text
bash ~/Projects/gradle-queue.sh :app:testDebugUnitTest \
  --tests "dev.claudephone.update.UpdateSafetyTest" \
  --tests "dev.claudephone.update.FullApprovalPersistenceTest" \
  --tests "dev.claudephone.engine.EngineUpgradeTest" \
  --tests "dev.claudephone.backup.PortableBackupTest"
bash ~/Projects/gradle-queue.sh :apivault:test \
  --tests "dev.claudephone.apivault.LegacyVaultStoreTest"
bash ~/Projects/gradle-queue.sh :policy:testDebugUnitTest \
  --tests "dev.claudephone.policy.ApprovalGrantsLegacyTest"
# instrumented göç testleri (cihaz/emülatör bağlıyken): BudgetMigrationTest, MemoryMigrationTest, HealthMigrationTest
```

## Cihazda elle kontrol (otomatik kanıtlanamayanlar)

Önceki sürümü kurup veri tohumla, aynı cihaza yeni sürümü `adb install -r` ile kur, sonra şunlara bak:

1. Uygulama ilk açılışta çökmeden ana ekrana gelir; log'da migration/Room "identityHash" hatası yoktur.
2. Bütçe: eski kayıtlar, kategoriler, plan satırları ve birikim hedefleri durur; tutarlar kuruşa çevrilmiş
   hâlde doğru görünür (çift çevirme yok: örn. 1250 ₺ kaydı 125.000 kuruş, 125.000.000 değil).
3. Sağlık: eski ölçümler/ilaç kayıtları görünür; `health.db` v1→v2 kitap tabloları boş ve hazır.
4. Hafıza: kayıtlı ekran rotaları (`nav_paths`) durur ve durumları ACTIVE okunur.
5. Onay modu: iş modu ve tam onay (`fullApproval`) önceki seçimde açılır; ASK seçiliyse tam onay beklenen
   gibi kapalıdır.
6. API kasası: kayıtlı servis tanımları ve anahtar varlıkları (son 4 hane) durur; sayaçlar sıfırlanmamış.
7. Motor: ilk sohbet motoru yeniden açar; `dsh-home/skills` altındaki beceriler ve oturum geçmişi durur.
   Telefon token'ı içeren `dsh-home/android/app-layer.patch.yml` dokunulmamış olmalıdır.
8. Yedek: eski sürümde alınmış ORIONBK1 yedeği yeni sürümde açılır; yanlış parola hiçbir dosyayı değiştirmez.
9. Vadeli: `futures.db` kayıtları (sanal portföy) aynen durur.
