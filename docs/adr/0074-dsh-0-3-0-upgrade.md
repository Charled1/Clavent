# ADR-0074 — Gömülü DSH 0.3.0-rc.2

## Bağlam

ADR-0023 ve ADR-0031 ile seçilen gömülü motorun 0.2.2-rc.5 sürümünü yükseltiyoruz.
Hedefler uzak MCP oturumunun kopma sonrası toparlanması, hatalı DeepSeek araç
argümanlarının yeniden denenmesi, alt ajan hatasının üst ajana iletilmesi,
iptal ve eşzamansız PTC hata yönetimi, kısmi arama sonuçları ve sıkıştırmada
görsel maliyetinin hesaba katılması. Bunlar üst sürümün değişiklikleridir.
Android profilinde PTC kapalı kalır.

## Karar

Ana paket ve Android eklentilerinin motor sözleşmesi tam olarak
`0.3.0-rc.2` sürümüne sabitlendi. npm kilidindeki 104 paket doğrudan
`zod@4.6.6` ister. Tek kopyayı koruyan override devam eder.

* Android şablonu hâlâ base, sdk-app ve bundle-android katmanlarından oluşur.
  SDK kök ajanları `ctx.agents.create/resume` ile yönetir. Uygulama bir
  agent-loop fabrikası çağırmıyor ve bildirimsel agents listesi vermiyor.
  Alt ajan şablonları ve konuşma modları filtre öncesi araç adlarını
  yama 19 üzerinden alır. Böylece bir filtre daha önce gizlenmiş araçları da
  değerlendirebilir. Plugin yöneticisine bağlı iki öneri satırı kapalıdır.
* `dsh-session` fork tohumunu üretir. `dsh-session-store` içindeki
  `validateSessionLog` kayıtları doğrular ve projeksiyonları oynatır.
  Mod, devam ve dosya gözlemi kayıtları için `appendPluginRecord` da buradan
  gelir. Çalışma verisini base profilinin session-data-persisted hizmeti taşır.
  Mevcut JSONL depolama seçimi korunur.
* SQLite sağlayıcısı Node'un `node:sqlite` modülünü kullanır. POSIX kilidi
  yama 01 üzerinden geçer. Koffi yalnız Windows kilidi için yüklenir.
  SQLite için ayrıca Android yerel eklentisi gerekmiyor. Windows Node 24.22.1
  üzerinde oluşturma ve yeniden açma denendi. SHA-256 ile doğrulanan
  `native-node24.22.1-c5b68634a6` arşivindeki arm64 libnode içinde
  `node:sqlite`, `DatabaseSync` ve `node_sqlite.cc` dizeleri bulundu.
  Modülün çalışması cihazda doğrulanmalı.
* `session-auto-resume` açılmadı. Yeniden başlatma sonrasında kendi devam
  mesajını gönderebilir. Uygulama bekleyen girdiyi kullanıcıya geri verir
  ve yama 21 tekrar çalışmasını engeller.
* Android profilinin yüklemediği `dsh-cua`, `dsh-cua-*`, `dsh-computer-use`,
  `dsh-office-frame-forwarding-bundle`, `dsh-read-aloud` ve
  `dsh-read-aloud-bundle` ayıklanır. Mevcut `dsh-client-ui-*` filtresi
  exec-host ve connectors paketlerini de kapsar. Sürüm özeti Gradle ile
  aynı girdi kümesini kullanır. Kotlin derleme çıktıları pakete etki etmez.

## Yama envanteri

Tabloda aksi yazılmadıkça hedef `@deepseek-ai/dsh-<paket>/lib/index.js`.
Değişim, yama uygulanmadan önce iki npm sürümündeki dosya içeriğini karşılaştırır.
Yerel dosyalar npm kurulumu sonrasında kopyalanır. 13, 19, 23 ve 24 için
[DSH-Android ana dalı](https://github.com/jackwener/DSH-Android/tree/9dda8b0144c08025e5872f3e587fe691598cba21/js/patches)
ve [bdd1b43](https://github.com/jackwener/DSH-Android/commit/bdd1b4381249615d542f62d2e012f80aed8f5138)
karşılaştırıldı. Lite, yerel `@snnh/dsh-llm-service-lite/lib/index.js`,
guard ise yerel `@dsh-android/plugin-guard/index.js` dosyasıdır.

| No | Hedef | Durum ve uyarlama |
|---|---|---|
| 01 | `@deepseek-ai/node-addon-system/lib/flock.js` | Aynı, Android kilidi |
| 02 | `node-addon-require-builtin/lib/index.js` | Aynı, dahili modüller |
| 04 | bash-local | Değişti, kabuk seçimi program.executable içinde |
| 05 | attachment-local, session-persistence-jsonl, fs-local | Üçü de değişti, fs-local için linkFile kancası |
| 06 | util-ripgrep | Aynı, PATH |
| 07 | official-bundles | Değişti, yeni şablonlar korunur |
| 09 | `sharp/dist/sharp.cjs` | Aynı, WASM |
| 10 | sdk-jsonrpc-server | Değişti, SDK uzantıları |
| 11 | sdk-jsonrpc-server | Değişti, timeZone yanında clientTimeZone ve TZ |
| 12 | spill-local | Değişti, Android temizliği |
| 13 | attachment-local | Değişti, UID sınırı ve desteklenmeyen dizin fsync hataları |
| 14 | Lite | Yerel, taşıma hataları ve credentials.normalizeApiKey |
| 15 | http-proxy | Aynı, istisna kalıpları |
| 16 | Lite | Yerel, kullanım ve ayrıştırma hataları |
| 17 | Lite | Yerel, ağ geçidi uyumluluğu |
| 18 | Lite | Yerel, başlıklar ve model erişimi |
| 19 | commands, tools | İkisi değişti, sahip kaydı katmanla silinir, rehberli araçlar dahil |
| 20 | plugin-market | Değişti, indeks indirme kancası |
| 21 | sdk-jsonrpc-server | Değişti, yönlendirme ve devamda permissionMode korunur |
| 22 | Lite | Yerel, muhakeme bildirimi |
| 23 | Lite | Yerel, şifrelenmemiş muhakeme tekrar gönderilmez |
| 24 | http-proxy, Lite | Aynı ve yerel, bağlantı hatasında önbellek sıfırlanır, IPv6 ve loopback ayrılır |
| 25 | mcp-client | Değişti, readOnlyHint yeni gönderim yolunda |
| 26 | mcp-client | Değişti, araç metaverisi aynı yolda |
| 90 | sdk-jsonrpc-server, tools, guard | SDK değişti, pipeline.js yeniden dışa aktarır, onay kodu tools/lib/shared-DQyaYz78.js içinde, guard yerel |
| 91 | guard | Yerel, otomatik onay yok |
| 92 | sdk-jsonrpc-server | Değişti, guard yoksa başlatma reddedilir |
| 93 | sdk-jsonrpc-server, guard | Değişti ve yerel, ret gerekçesi korunur |

## Doğrulama

Windows x64 üzerinde Node 26.13.1 ile aynı paketleyici kullanıldı. Boyutlar
ZIP girdilerinin sıkıştırılmamış toplamıdır. Testler için sonradan eklenen
Windows yerel dosyaları hariçtir.

| Sürüm | Ağaç (bayt) | ZIP (bayt) | Dosya |
|---|---:|---:|---:|
| 0.2.2-rc.5 | 81 479 327 | 23 553 068 | 8 830 |
| 0.3.0-rc.2 | 93 414 061 | 26 821 976 | 9 778 |

`node --test engine/test/` ile 227 test, engine ve trace paketlerinde
92 Kotlin testi geçti. ktlint, detekt ve `:app:buildDshEngine` başarılı.
Canlı SDK testleri yerel sahte model ve MCP sunucusuyla izinleri, koruma
eklentisi kaldırıldığında başlatmanın reddini, araç görünürlüğünü ve
çatallanan konuşmada onayın korunmasını sınar.

## Risk ve geri dönüş

Sürüm adayı özel JS uygulama ayrıntılarını ve içerik özetli dosya adlarını
değiştirebilir. Yükseltmede yamalar tam bağlamla uygulanmalı, profil denetimi
ve gerçek SDK onay testleri geçmeli. Cihazda eski konuşmayı aç, çatalla,
görsel ekle, alt ajan izinlerini ve reddedilen yazmanın çalışmadığını doğrula.
Motoru yeniden başlatıp bekleyen girdinin yinelenmediğini kontrol et.
Sürüm geçişinden önce oturumları yedekle. Geri dönüş için yükseltme commit'ini
geri alıp APK'yı yeniden derle. Eski motorun okuyamadığı kayıtlar varsa
yedekten dön. Yeni sürümün yazdığı günlüklerin geriye uyumluluğu doğrulanmadı.
