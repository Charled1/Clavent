# Clavent

![35 saniyede Clavent: telefonun içindeki ajan bir işi adım adım yapar, gelen mesajdan emir almaz, göndermeden önce sorar; bütçe, sağlık, spor ve vadeli alanları tek ajanın içindedir](docs/media/clavent-tr.gif)

*Uygulamanın kendi ekranlarından ve sözlerinden çizildi; örnek veriler ve başlangıç ayarı, telefon kaydı değildir. Gelen mesaj ve vadeli kural denetimi temsilidir.*

![Dört ekran: ortada Clavent ve çevresinde alanları, mesaj gitmeden önce çıkan kart, maaşa kadar günde harcanabilecek para ve kurallardan geçip onay bekleyen vadeli emir](docs/media/screens-tr.png)

Clavent, tek kullanıcı için kişisel, cihaz üzerinde çalışan bir Android ajanıdır. Bir uygulama mağazasından yayımlanmaz; uygulamaya yan yüklenir. Ajan motorunu telefonun kendisinde çalıştırır: sohbet ve görevler gömülü bir motor sürecinde koşar, telefon yetenekleri ise aynı uygulamadaki politika motorunun koruduğu yerel bir MCP sunucusu (`phone-mcp`) üzerinden motora açılır.

Yetki telefondadır. Her telefon aracı çağrısı aynı politika denetimlerinden geçer, hassas eylemler telefonda sorulur ve ekrandan, bildirimlerden, webden ya da mesajlardan okunan içerik modele güvenilmez veri olarak verilir — asla talimat olarak değil.

> İngilizce belge: [README.md](README.md)

## Özellikler

- **Tek ev** — Clavent ortada, alanları ve uygulamaların çevresinde durur; yüzüne dokununca günün açılır. Aynı küçük sohbet balondan, güç tuşundan ve kilit ekranından gelir; beş görünüşten biri seçilir.
- **Gömülü ajan motoru** — varsayılan sohbet/görev motoru cihaz üzerinde, ayrı bir süreçte çalışır (Node/libnode; ilk sohbet için proot gerekmez). Model sağlayıcıları Ayarlar'dan yapılandırılır; sağlayıcı/model keşfi ve bağlantı testi vardır.
- **Telefon araçları (`phone-mcp`)** — ekran okuma ve etkileşim, bildirimler, uygulamalar, dosyalar, sistem kontrolleri, kişiler/takvim, kamera çekimi ve daha fazlası; risk seviyeleri olan ve etkisi doğrulanan MCP araçları olarak sunulur.
- **Ekran zekâsı** — erişilebilirlik ağacı okuma, cihaz içi OCR, ajanın ekranı devralmadan çalışabildiği arka plan (sanal) ekranı ve ekran hâlâ uyuyorsa oynatılan kayıtlı navigasyon yolları.
- **Telefonda onaylar** — riske orantılı onay kartları. İlk kurulumda okumalar serbest koşar, yazmalar sorar, hassas ve tehlikeli eylemler sorar. Sahibi bunu kural bazında, süreli olarak ya da tam onay kipiyle gevşetebilir; her karar denetlenir.
- **Otomasyon** — model çağrısı olmadan çalışan deterministik YAML konektörleri ile zamanlı/olay tetikleyicileri, yeniden başlatmaya dayanan kalıcı görev kuyruğu ve çok adımlı görev şablonları.
- **Ses** — uyandırma sözcüğü, konuşmayı metne çevirme, metni konuşmaya çevirme (cihaz içi Türkçe okuma sesi dahil) ve konuşarak araya girilebilen sesli mod. Canlı kullanımda ajan ekranda çalışırken konuşursun; ekrana dokununca telefon yine sende olur.
- **Hafıza ve brifingler** — açık, şifreli kullanıcı hafızası, ekran hafızası notları (varsayılan kapalı), bildirim geçmişi, proaktif akış ve yazılı sabah/akşam özetleri.
- **Para işleri, yerelde** — tamamen yerel bütçe deposu (Room, yalnız cihazda), anahtarsız genel fiyat kaynaklarıyla beslenen yatırım portföyü ve gerçek emirlerin biyometrik kapı + ajanın değiştiremediği sert limitler arkasında cihaz onayıyla geçtiği vadeli araştırma/emir kapısı alanı.
- **Tarayıcı ve mini uygulamalar** — ajanın aynı ekran araçlarıyla sürebildiği gömülü tarayıcı ve ajanın yazdığı, tek politika denetimli köprü arkasında WebView'de çalışan mini web uygulamaları.
- **Sağlık ve spor alanları** — yerel sağlık takibi (ölçümler, ilaç/takviyeler) ve takip edilen takımların canlı skorlarıyla spor alanı.
- **Hedefler** — kullanıcı hedefini söyler, ajan adımları önerir, arka planda üzerinde çalışır ve evet gerektiren her şeyi önce sorar.
- **Kullandıkça gelişir** — ajan yapamadıklarını yazar, kendine küçük bir alet önerebilir (kullanıcı metnini bir kez okuyup onaylar, alet kapalı bir kutuda çalışır) ve cevabını telefonun bildiği on küçük işten sınava girer; sürümler böylece karşılaştırılır.
- **Salt okunur e-posta** — Gmail, iCloud, Yahoo, Yandex ya da herhangi bir IMAP sunucusu, uygulama parolasıyla. Posta gönderen, silen ya da işaretleyen kod yoktur; giriş postası olduğu anlaşılanların kodu ve bağlantısı modele gösterilmez.
- **Uzak MCP ve beceriler** — uzak MCP sunucuları ve ajan becerileri eklenir, tek tek açılıp kapanır ve her dış araç aynı onay kapısından geçer; dış sonuçlar güvenilmez veri sayılır.
- **Bilgisayardan bağlanma** — bilgisayardan `adb forward` + phone-mcp portu ve token'ı ile her MCP istemcisi telefon araçlarına bağlanır. Port Ayarlar → MCP ve beceriler sayfasında gösterilir, token yalnız cihaz onayı sonrası kopyalanabilir (bkz. [docs/computer.md](docs/computer.md)).
- **Yedekler** — cihazda şifreli yedek ve geri yükleme, isteğe bağlı taşınabilir bölüm ile.
- **Çevrimdışı yedek** — ağ yokken basit metin sorularını (araçsız, görevsiz) cihaz içi düz sohbet modeli yanıtlayabilir.

## Güvenlik modeli

- **Her araçta PolicyEngine.** Hiçbir telefon aracı politika motorunu atlayamaz. Araç sözleşmeleri (`PhoneTool`, `ToolResult`, `PolicyEngine`) sabit arayüzlerdir.
- **Hardline kuralları kodda sabittir** (`policy/Hardline.kt`) ve bir istem, bir yapılandırma dosyası ya da çalışma alanındaki bir dosyayla gevşetilemez: ekran araçları, sahibi bir uygulamayı ayrı tutmadıkça banka ve ödeme uygulamalarına girmez; bilinen yıkıcı kabuk komutları, uygulama kaldırma, gizli anahtarları döküm etme ve uygulamanın kendi politika/anahtar deposu dosyalarına yazma reddedilir. Kabuk denetimi komutun kendisini okur; ajanın çalıştırdığı bir betik dosyasının **içine bakmaz**.
- **Onaylar riske göre.** `READ` doğrudan koşar, `WRITE` sorabilir, `SENSITIVE`/`DANGEROUS` sorar. Yalnız sahibinin açabildiği tam onay kipinde kart neredeyse yalnız para hareketinde kalır: bunu kabul ediyorsan kullan.
- **Güvenilmez sarma.** Ekran, bildirim, web ve mesaj içeriği `<untrusted>` sarmalıyla döner; böylece enjekte metin talimat değil veri sayılır.
- **Denetim kaydı cihazda.** Kararlar yerelde incelenmek üzere saklanır; API anahtarları, token'lar ve bildirim içeriği loglara yazılmaz.
- **Sırlar Android Keystore'da.** Sağlayıcı API anahtarları şifreli depoda yaşar; motora yalnız değişken adları gider. phone-mcp sunucusu yalnız loopback'te dinler, sabit zamanlı karşılaştırılan rastgele token kullanır, her açılışta ephemeral port açar ve kimliğini motora HMAC probe ile kanıtlar.
- **Yetenek sıralaması.** En az kırılgan yol önce: sistem API → intent/derin bağlantı → Shizuku/root → son çare olarak ekran otomasyonu.

Ayrıntılı tehdit modeli için bkz. [docs/threat-model.md](docs/threat-model.md).

## Kullanmadan önce bil

- Ajan telefonunu bir dil modeliyle kullanır ve modeller hata yapar. Sor kipiyle başla, çalışırken izle.
- Sağlık alanı tıbbi cihaz değildir. Tehlikeli ölçüm sınırları bir doktorca incelenmedi; kendini kötü hissediyorsan uygulamayı bekleme.
- Vadeli alanı, borsa anahtarını verip açarsan gerçek emir gönderebilir. Para kaybedebilirsin; önce sanal portföyde dene.
- Fiyatlar, skorlar ve sayfalar üçüncü taraflardan kendi koşullarıyla gelir; yanlış olabilir ya da kesilebilir.

## Kurulum

İmzalı APK dosyasını [Releases](https://github.com/Charled1/Clavent/releases) sayfasından indir ve yanındaki `.sha256` dosyasıyla karşılaştır. Sonraki sürümler Ayarlar → Hakkında sayfasından kurulur.

## Gereksinimler

- Android 10 veya üzeri (minSdk 29), gömülü motor için arm64 cihaz.
- Tek kullanıcılı, yan yüklenen kurulum — hesap sistemi ve mağaza dağıtımı yoktur.
- Shizuku isteğe bağlıdır; bulunduğunda kabuk/ekran yeteneklerini güçlendirir.
- Root isteğe bağlıdır; yokken yetenekler Shizuku'ya ya da erişilebilirliğe düşer.

## Derleme

Derleme makinesinde JDK 21 ve Android SDK gerekir (aşağıdaki komutlar `JAVA_HOME`/`ANDROID_HOME` ayarlı olağan yerel kurulumu varsayar).

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
node --test engine/test/
```

Windows PowerShell'de projenin kendi betiği kullanıcı testi derlemesini kurar:

```powershell
powershell -ExecutionPolicy Bypass -File scripts/user-test-build.ps1 -Install
```

Release derlemeleri repo dışında tutulan bir imzalama yapılandırması kullanır (`keystore.properties`, git tarafından yok sayılır); yoksa release derlemesi imzalamayı reddeder.

## Mimari

Gradle modülleri (`settings.gradle.kts`):

| Modül | Rol |
|---|---|
| `:app` | Compose arayüzü, navigasyon, uygulama bağlantıları |
| `:engine` | Gömülü ajan motoru süreci ve istemcisi |
| `:mcp` | `phone-mcp` sunucusu (loopback, token korumalı) ve uzak MCP istemcisi |
| `:policy` | PolicyEngine, hardline listesi, onaylar, denetim kaydı |
| `:tools` | Telefon araçları (ekran, sistem, iletişim, uygulamalar, dosyalar, bildirim) |
| `:chat` | Sohbet oturumları, beceriler, görev koşuları |
| `:automation`, `:proactive` | YAML konektörler, tetikleyiciler, kalıcı kuyruk; proaktif akış |
| `:browser` | Gömülü tarayıcı |
| `:voice`, `:assistant`, `:overlay` | Uyandırma sözcüğü/STT/TTS, varsayılan asistan oturumu, yüzen balon |
| `:memory`, `:data` | Ekran hafızası, bildirim geçmişi, Room depoları |
| `:budget`, `:invest`, `:futures`, `:health`, `:sports` | Yerel para, portföy, vadeli emir kapısı, sağlık ve spor alanları |
| `:keepalive` | Ön plan servisi ve arka planda yaşama |
| `:shizuku`, `:selfadb`, `:unlock` | Shizuku kabuğu, yerleşik ADB bağlantısı, ekran kilidi/uygulama kasası |
| `:apivault`, `:settings`, `:decision` | Şifreli API anahtar kasası, ayar deposu, karar modeli |
| `:eval` | Altın görev değerlendirme kümeleri |

Temel kararlar [docs/adr/](docs/adr/) altındaki mimari karar kayıtlarında tutulur.

## Destek

Clavent ücretsiz ve öyle kalacak; hiçbir özellik desteğe bağlı değil. İşine yarıyorsa [bir kahve ısmarlayabilirsin](https://buymeacoffee.com/claventoffh).

## İletişim

Hatayı uygulamadan bildirebilir (Ayarlar → Hakkında → Geri bildirim; göndermeden önce metni okursun) ya da claventofficial@gmail.com adresine yazabilirsin. Güvenlik sorunlarını herkese açık kayıt yerine postayla ilet.

## Lisans

Bu proje **GNU General Public License v3.0 (GPL-3.0)** ile lisanslanmıştır — bkz. [LICENSE](LICENSE). Üçüncü taraf bileşenler kendi lisanslarını korur; bkz. [NOTICE](NOTICE), `app/src/main/assets/licenses.json` ve `docs/legal/third-party-audit.md`.
