# ADR-0063: Shizuku'suz kendi ADB bağlantısı (kablosuz hata ayıklama eşleştirmesi)

Tarih: 2026-12-12 — Durum: **kabul** (2026-12-12, kullanıcı kararlarıyla)

## Bağlam

Orion bugün ayrıcalıklı kabuğu yalnız Shizuku'nun user service'i üzerinden alıyor (`ShizukuShell.exec`,
`shizuku/src/main/java/dev/claudephone/shizuku/ShizukuShell.kt:214-221`, uid 2000). Kurulum sihirbazı da
Shizuku'ya bağlı: 2 sn'lik yoklama ve READY olunca erişilebilirliği sormadan açma
(`app/src/main/java/dev/claudephone/ui/setup/SetupScreen.kt:92-115`; `settings/src/main/java/dev/claudephone/setup/SetupSteps.kt:10`).
Kablosuz hata ayıklama bugün yalnız **okunuyor** (`adb_wifi_enabled`, `SetupScreen.kt:104-105`); manifest'te
`WRITE_SECURE_SETTINGS` yok. ADR-0003:13'teki "kablosuz hata ayıklamayı açıp Shizuku'yu başlatma" planı kodda uygulanmadı.
`CapabilityRouter` da ADR-0003'te anlatılmasına rağmen kodda yok; `Health.kt:7` uygulamada root katmanı olmadığını söylüyor.

Kullanıcı deneyimi açısından Shizuku kurulumu bir duvar: Shizuku'yu indir, geliştirici seçeneklerini aç, kablosuz hata
ayıklamayı aç, eşleştir, geri dön. Android 11+ kendi içinde bir ADB daemon'u (`adbd`) çalıştırdığı ve kablosuz hata
ayıklama açıkken bunu TLS ile ağa açtığı için, aynı cihazdaki bir uygulama kendi adbd'sine istemci olarak bağlanabilir.
Mika bunu yapıyor: kendi ADB istemcisi, TLS 1.3 + SPAKE2 eşleştirmesi, RSA-2048 anahtar (AndroidKeystore ile sarılı
PKCS#8) ve yalnız cihazın kendi adreslerine bağlanma (`github.com/wangzan101/Mika`, Apache-2.0,
`core/src/main/kotlin/com/wangzan101/mika/core/device/adb/`). DSH Go ve LADB benzeri uygulamalar da aynı yolu kullanıyor.

Sınırlar:
- Kablosuz hata ayıklama **Android 11+**; TLS exporter (`android.net.ssl.SSLSockets.exportKeyingMaterial`) **API 31+**
  (sınıf API 29, metot API 31). minSdk 29, targetSdk 28 (ADR-0059), compileSdk 36.
- Eşleştirme portu ile bağlantı portu farklıdır; ikisi de rastgele ve her açılışta değişir. mDNS tipleri:
  `_adb-tls-pairing._tcp`, `_adb-tls-connect._tcp`.
- ADB anahtarı cihazda yetkilendirilirse uid 2000 kabuk verir; bu, Shizuku'nun verdiğiyle aynı sınıftır ama
  anahtarın çalınması ciddi bir risk oluşturur.
- HyperOS'ta `input`, `pm grant` ve bazı `settings` yazmaları için "USB hata ayıklama (Güvenlik ayarları)"
  gerekebilir; bu ayar Mi hesabı/SIM isteyebilir. Bu ADR o kısıtı ortadan kaldıramaz.

## Karar

> Kabul edilen karar (2026-12-12).

1. **Yetki yolu tek kapı kalır; self-ADB yalnız yedek (fallback) yoldur.** `PrivilegedShell` arayüzü eklenir;
   `ShizukuShell` ve yeni `AdbWirelessLink` bunun uygulamalarıdır. **Shizuku çalışıyorsa her zaman Shizuku
   seçilir; self-ADB yalnız Shizuku çalışmıyorsa ve cihaz eşleşmişse devreye girer** (kullanıcı kararı 1).
   Root/`CapabilityRouter` bugün kodda yok; bu ADR onları yeniden yazmaz. Ajan hiçbir zaman ham ADB akışına
   erişmez; her komut `Hardline.blockedShell` → `PolicyEngine` → onay → audit yolundan geçer
   (`ShellTool.kt:40-60`). `PhoneTool`, `ToolResult`, `PolicyEngine` arayüzleri değişmez.
2. **Taşıma: kendi saf-Kotlin ADB istemcimiz; yalnız Android 12+ (API 31+).** Yeni çalışma zamanı kütüphanesi
   yok. TLS 1.3 platformdan; exporter yalnız API 31+ için `SSLSockets.exportKeyingMaterial`. **API 29-30'da
   self-ADB yolu tamamen kapalıdır (disabled)**; Shizuku/erişilebilirlik yolu sürer (kullanıcı kararı 2).
   Alternatif kütüphane yolu (libadb-android + Conscrypt) ancak yeni bir ADR değişikliğiyle seçilebilir.
3. **Eşleştirme.** `NsdManager` ile `_adb-tls-pairing._tcp` keşfi; kullanıcı 6 haneli kodu girer; TLS 1.3 (iki taraf da
   self-signed, zincir doğrulanmaz) → TLS exporter (`"adb-label\u0000"`, 64 bayt) → SPAKE2 parolası = kod + exporter →
   BoringSSL uyumlu SPAKE2 (Alice/Bob, `"adb pair client\u0000"` / `"adb pair server\u0000"`) → HKDF-SHA256 →
   AES-128-GCM PeerInfo (8192 bayt; tür 0 = ADB public key, 1 = GUID). 6 baytlık başlık: sürüm 1, tür, `uint32 BE` uzunluk.
   SPAKE2 saf Kotlin uygulanırken yalnız AOSP/BoringSSL test vektörleriyle bit düzeyinde doğrulanır; sabit zamanlılık
   hedeflenmez (eşleştirme kodu ekranda görünür, oturum tek kullanımlıktır) ama karar not edilir.
4. **Bağlantı (v1 = yalnız kabuk; yalnız 127.0.0.1).** `_adb-tls-connect._tcp` portu keşfedilir (NsdManager);
   **yalnız `127.0.0.1:<port>`**'a bağlanılır (kullanıcı kararı 5). Alan adı çözülmez; mDNS sonucu cihazın kendi
   arayüz adreslerinden birine ait değilse reddedilir ve yine yalnız loopback portuna gidilir. Kaynak sırası:
   son çalışan port önbelleği → mDNS. ADB el sıkışması: `CNXN` → `STLS` → TLS 1.3 → `CNXN` → `OPEN("shell:...")`.
   v1'de yalnız kabuk (`shell:`) vardır; sanal ekran/görev taşıma gibi Shizuku Binder yetenekleri self-ADB'de yoktur.
5. **Anahtar.** RSA-2048; PKCS#8, AndroidKeystore'daki dışa aktarılamayan AES anahtarıyla AES-GCM sarılır ve uygulama
   özel dizininde saklanır (`filesDir/self-adb/`). Anahtar loglanmaz, ekranda gösterilmez, **yedek/dışa aktarmaya
   girmez**: ADR-0062 yedek kataloğu yalnız seçili kökleri alır ve `self-adb/` kökü açıkça hariç tutulur.
   "Unut" anahtarı siler; cihazdaki yetki için kullanıcıya Eşleşmiş cihazlar / "ADB yetkilerini iptal et" yolu gösterilir.
   Anahtar okunamazsa sessizce yenisi üretilmez; kullanıcıya "yeniden eşleştir" denir.
6. **Kurulum sihirbazı.** Shizuku adımı korunur (Shizuku tercih edilen yoldur); Shizuku çalışmıyorsa "Shizuku
   yokken Orion'ün kendi bağlantısı" seçeneği çıkar: Wi-Fi, geliştirici seçenekleri, kablosuz hata ayıklama,
   eşleştirme kodu. Kod girişi, eşleştirme diyaloğu kapanmadan yapılabilmeli: **bildirim `RemoteInput`'u**
   (kullanıcı kararı 4; diyalog kapanınca eşleştirme iptal olur). Kullanıcıya "bu ne yapar, ne yapmaz" açıkça
   yazılır: root değil, yalnız kabuk (uid 2000); HyperOS ek ayar isteyebilir.
7. **Yeniden başlatma.** Eşleşmiş anahtar kalıcıdır. Uygulama `WRITE_SECURE_SETTINGS`'i manifest'te bildirir ve
   izin **bir kez** `adb shell pm grant <paket> android.permission.WRITE_SECURE_SETTINGS` ile verilir
   (kullanıcı kararı 3). Kablosuz hata ayıklama kapalıysa `BOOT_COMPLETED` + Wi-Fi hazır olayından sonra
   `adb_wifi_enabled=1` yazılır ve otomatik yeniden bağlanılır; AOSP `AdbDebuggingManager` güvenilmeyen ağda ya da
   Wi-Fi hazır değilken değeri geri `0` yapabildiği için en az iki kez denenir. İzin yoksa kullanıcıya tek dokunuşla
   Kablosuz hata ayıklama ekranı gösterilir. Port her seferinde yeniden keşfedilir. İzin, eşleştirme sonrası
   kullanıcı onayıyla kendi kabuğumuzdan `pm grant` ile alınır ve audit'e yazılır; HyperOS bunu reddederse
   "Güvenlik ayarları" yönlendirmesi yapılır.
8. **Sınırlar.** Komut ≤ 2048 bayt, çıktı ≤ 64 KiB, varsayılan 30 sn / en çok 120 sn; komutlar `Mutex` ile sıraya dizilir;
   çıktı `<untrusted>` sarmalında döner. Uygulama hiçbir port dinlemez; `adb tcpip 5555`, `ro.adb.secure=0` veya
   `adb_keys` yazma yasaktır. Mini uygulamalar/WebView bu akışa erişemez (ADR-0061 köprü kuralı).
9. **Bağımlılık.** v1'de yeni çalışma zamanı bağımlılığı yok. Mika'nın Apache-2.0 kodu referans alınır/uyarlanırsa
   `NOTICE` ve dosya başlıklarında atıf korunur; bu bir kaynak düzeyi yeniden kullanımdır, kütüphane bağımlılığı değildir.
   Conscrypt, native SPAKE2 veya başka bir kütüphane gerekirse **yeni ADR** gerekir (CLAUDE.md kural 7).
10. **Testler.** Sahte ADB sunucusuyla eşleştirme + bağlanma + `shell echo`; yanlış kod; port değişimi; yerel olmayan
    adrese bağlanma reddi; anahtar okunamaz; bağlantı düşünce artan beklemeyle yeniden deneme; `PolicyEngine`/`Hardline`
    regresyonu; 64 KiB çıktı sınırı; API 29-30'da özelliğin kapalı olduğu. SPAKE2 için AOSP/BoringSSL vektörleri.
11. **Geri dönüş.** Ayar anahtarıyla ADB yolu kapatılır, bağlantı kesilir, Shizuku yolu aynen çalışır. HyperOS'ta
    eşleştirme sistemi çökertirse kullanıcı Shizuku'ya dönebilir; anahtar silinir.

## Sonuçlar

- Artı: Shizuku kurulumu zorunlu olmaktan çıkar; aynı kabuk yetkisi (uid 2000) kendi uygulamamız içinden alınır.
- Artı: Yeni çalışma zamanı kütüphanesi yok; platform TLS ve mDNS yeterli (API 31+).
- Artı: PolicyEngine/Hardline/audit tek kapı olarak kalır; ADB yeni bir kaçış yolu değildir.
- Artı: Eşleşmiş anahtar yeniden başlatmada kalır; port değişse de mDNS/önbellek ile yeniden bağlanılır.
- Eksi: SPAKE2 ve ADB protokolü bizim bakımımızda; kripto uyumu test vektörlerine bağlı.
- Eksi: HyperOS'ta "Güvenlik ayarları", Mi hesabı/SIM, pil öldürmesi ve olası eşleştirme çökmesi gibi dış riskler.
- Eksi: API 29-30'da ADB yolu yok (TLS exporter API 31).
- Eksi: `WRITE_SECURE_SETTINGS` olmadan her yeniden başlatmada kullanıcı kablosuz hata ayıklamayı açmak zorunda.
- Cihazda doğrulanmalı: 14T Pro'da eşleştirme, mDNS, port değişimi, yeniden başlatma, `pm grant`, ekran kapalıyken soket.

## Alternatifler

- **libadb-android + Conscrypt:** hazır ve kanıtlanmış; ancak spake2-java/spake2-c LGPL-3.0, native `.so`, Conscrypt ~2-4 MB/ABI,
  tek bakımcı ve güvenlik denetimi yok. Yeni bağımlılık ADR'si ve lisans yükü nedeniyle v1 için reddedildi (yeniden değerlendirilebilir).
- **Shizuku yöneticisinin ADB kodunu uyarlama:** Apache-2.0 ve gerçek cihazda kanıtlı; ama native libadb derlemesi ve
  gizli platform Conscrypt bağımlılığı, Shizuku iç yapısına bağlı bakım. v1 için reddedildi.
- **`adb tcpip 5555`:** bir kez USB/bilgisayar veya başka yetki ister; TLS yok, LAN'da sabit port. Hedefi karşılamaz ve
  güvenlik gerilemesi; reddedildi.
- **Shizuku'yu yalnız önyükleme için kullanmak:** bugün çalışır ama Shizuku kurulumu zorunlu kalır; P0-02'nin amacına aykırı.
- **Erişilebilirlikle sistem diyaloğunu sürmek:** transport değil, yalnız kod girişi kolaylığı; isteğe bağlı yardımcı olarak bırakıldı.

## Kullanıcı kararları (2026-12-12, kabul)

1. Self-ADB yolu **yalnız yedektir**: Shizuku çalışmıyorsa kullanılır, Shizuku tercih edilir.
2. **Yalnız Android 12+ (API 31+)**; altında self-ADB kapalıdır.
3. Uygulama `WRITE_SECURE_SETTINGS` alır (manifest'te bildirilir, bir kez `adb shell pm grant` ile verilir);
   yeniden başlatma sonrası kablosuz hata ayıklamayı açıp otomatik yeniden bağlanır.
4. Eşleştirme kodu **bildirim `RemoteInput`** ile girilir.
5. v1 **yalnız kabuk**; bağlantı **yalnız `127.0.0.1`**'ye.

Kalan cihaz riski (bu ADR'yi değiştirmez, elle doğrulama ister): 14T Pro / HyperOS'ta eşleştirme diyaloğu,
mDNS görünürlüğü, `pm grant`, yeniden başlatmada port değişimi ve ekran kapalıyken soket davranışı.
"Saf Kotlin kendi istemci" (alternatifler bölümündeki libadb reddi) bu ADR ile kabul edilmiştir.
