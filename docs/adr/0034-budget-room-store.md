# ADR-0034: Bütçe deposu Room, yerel Compose ekranı

**Durum:** Kabul · **Tarih:** 2026-11-26 · ADR-0033'ün (gömülü Actual) yerini alır; ADR-0018'in Markdown notu yalnız bir
kerelik taşıma kaynağı olarak kalır.

## Bağlam
ADR-0033 Actual Budget'ın olgun arayüzünü WebView'de göstermek için gömülü sync-server'ı seçmişti. Arayüz Android
WebView'de çalışamıyor: WebView cross-origin isolation vermiyor, `SharedArrayBuffer` yok (emülatör WebView 113 ve
telefonun güncel WebView'ünde doğrulandı). Kullanıcı yerel Compose ekranını ve uygulamanın kendi veritabanını seçti;
Obsidian'a bağımlılık da istemiyor. Spec: `docs/superpowers/specs/2026-11-25-native-budget-room-design.md`.

## Karar
- Bütçe verisi uygulama özel depolamasında `budget.db` (Room) içinde; tek gerçek kaynak. Tablolar: `category`,
  `entry`, `plan_row`. Tutarlar tam TL `Long` (mevcut `Money` birimi).
- Yeni bağımlılıklar: `androidx.room` (runtime, ktx, compiler, testing) ve KSP; Room Gradle eklentisi şemayı
  `app/schemas/`'a dışa aktarır, şema JSON'ları commit'lenir. Her şema değişikliği migration + migration testi ister.
- `budget_*` araçlarının adı, şeması ve politika yönlendirmesi değişmez; `BudgetStore` arayüzünün arkasına
  `RoomBudgetStore` geçer. Ekran aynı veritabanının `Flow` sorgularını izler.
- Tohum kategori adları (Konut, Market, Ulaşım…) kullanıcı verisidir, arayüz metni değil; bu yüzden `strings.xml`
  dışında, kodda tohum olarak durur ve yeniden adlandırılabilir.
- Gömülü Actual sunucusu, köprüsü, runtime zip'i, derleme görevi, loopback cleartext istisnası ve Actual sırları
  kaldırılır; cihazdaki `<filesDir>/actual` bir kez temizlenir. Gömülü Node motoru DSH için kalır.
- Bütçe Obsidian'a yazılmaz.

## Reddedilenler
- Çerçeve SQLite (`SQLiteOpenHelper`): bağımlılık yok ama canlı güncelleme, migration ve eşleme elle; hata yüzeyi büyük.
- Aylık Markdown notunda kalmak: fiş, aylar arası analiz ve sonraki dilimler için zayıf; Obsidian bağımlılığı.
- Actual'ı yalnız depo olarak tutmak: arayüz olmadan Node sunucusu, token ve köprü taşımaya değmez.

## Sonuçlar
- Diğer asistanlar bütçeyi Obsidian'dan göremez (kullanıcı kabul etti).
- APK küçülür (Actual runtime'ı çıkar); derleme KSP yüzünden biraz uzar.
- Room/DAO testleri JVM'de değil cihaz/emülatörde (`androidTest`) koşar; saf mantık JVM'de kalır.

## Ek (2026-12-06): tek havuz, kuruş, şema v5
- Tutarlar kuruş (`Long`, ×100). `MIGRATION_4_5` entry/recurring/category_limit/plan_row tutarlarını ve hedef
  hedef/pay alanlarını 100 ile çarpar; geçiş testi `BudgetMigrationTest.v4ToV5MultipliesEveryAmountIntoKurus`.
- Aylık plan kavramı kalktı: `plan_row` tablosu yerinde durur (geçiş güvenliği) ama hiçbir hesap onu okumaz. Günlük
  sınır, ana paradan çıkan tek havuzdan gelir (`BudgetPool`, spec `docs/superpowers/specs/2026-12-06-budget-pool-design.md`).
- Birikim payı Room'da değil `MainMoneyPrefs` (`saving_share`) içindedir; taşıma, "Birikim" kategorili yatırım kaydıdır.

**Ek (2026-12-25, 1.8):** Eski notlardan bir kerelik taşıma ve Actual temizliği işini bitirdi; kodu kaldırıldı. `BudgetStore`'un
tek gerçek uygulaması `RoomBudgetStore`, testler bellekteki `MemoryMonths` ile çalışır.
