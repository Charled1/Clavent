# Kapsam: telefon sürümü tasarımla birebir mi?

Kaynak: "Clavent, sayfa sayfa" ve "Clavent motoru: tam tasarım" (30 Aralık 2026). Her satır bir karar ya da ekran.
**Durum:** `yok`, `kısmen`, `yazıldı` (kod var, kanıt yok), `kanıtlı` (yandaki kanıt gerçekten koştu), `telefon` (yalnız gerçek telefonda kanıtlanır).
Bir satır, kanıtı koşmadan "kanıtlı" olmaz. B9-B11, D6, F14, G10, G11, H5 ve I1-I4 satırları proje sahibinin 31 Aralık incelemesinden sonra eklendi.

## A. Düzeltmeler
| No | İş | Kanıt | Durum |
|---|---|---|---|
| A1 | Günlük tutar aşılınca öteki günlerden düşer, ekran söyler | MoneyMathTest | kanıtlı |
| A2 | Bütçe'deki 8 mantık hatası | BudgetFixesTest | kanıtlı |
| A3 | Vadeli'deki 4 mantık hatası | FuturesFixesTest | kanıtlı |
| A4 | Otonomda veri okuyup dışarı yollayan iş yeniden sorar | OutboundTest, DshApprovalsTest | kanıtlı |
| A5 | Tarayıcı kimliği: "Linux, Chrome 124" satırı kalkar | BrowserAgentTest | kanıtlı |

## B. Görünüm ve gezinme
| No | İş | Kanıt | Durum |
|---|---|---|---|
| B1 | Koyu mat lacivert, kemik, yumuşak sarı; Unbounded ve Onest yazıları | 599 ekran resmine bakıldı | kanıtlı |
| B2 | Logo: kanatlı telefon, gün doğumu, ikon ve tek renk ikon | Öykünücü resmi: açılış, Ev, bildirim simgesi | kanıtlı |
| B3 | Ev: "Sen uyurken N iş bitti", biten işler açıkça, Hepsini durdur | Ekran resmi, durum testi | kanıtlı |
| B4 | Alt çubuk: Ev, Sohbet, Menü, Kayıt; altta hep yazı alanı ve ses | Öykünücü resmi | kanıtlı |
| B5 | Menü: bugünkü 16 başlık aynı sırayla, canlı satır, sohbetler ve arama | Öykünücü resmi: 16 başlık ve Alanlar | kanıtlı |
| B6 | Sohbet: onay kartı içinde, + düğmesinde 10 seçenek | Ekran resmi, ApprovalSheet testleri | kanıtlı |
| B7 | 30 ajan karakteri, eşyasıyla tanınır, işi yoksa uyur | yeni-kadro resmi | kanıtlı |
| B8 | Büyük yazı, kontrast, dokunma alanı 48 dp | ContrastTest, dokunma testleri, NewPagesShotsTest büyük yazı | kanıtlı |
| B9 | Sohbet listesi: projeler, sabitleme, arşiv, arka planda süren işler, arama | Mevcut testler, ekran resmi | kanıtlı |
| B10 | Uygulama kapalıyken çalışanlar kalır: yüzen balon, ana ekran araçları, hızlı ayar düğmeleri, asistan tuşu, uyandırma sözü; yeni renk ve işaretle | ClosedAppTest, sonra telefon | yazıldı |
| B11 | Öteki uygulamalarda metin seçince "Clavent'e sor" ve "Clavent'e kaydet" kalır | ClosedAppTest, öykünücü resmi: kaydet ve paylaş | kanıtlı |
| B12 | Tek sohbet: Ev, Sohbet, alan sayfaları, ses ve balon aynı sohbete yazar; ayrı sohbet yalnız Sohbetler'den açılır, kilitli telefonda kendiliğinden ayrılır; mod ve model bir kez görünür | PersonalAgentTest, OneHomeTest, öykünücü | kanıtlı |
| B13 | Ajanlar o sohbette yalnız iş başlayınca, işini yazarak belirir, bitince çekilir | SubagentCardsTest, öykünücü | kanıtlı |
| B14 | Resim, video ve dosya sohbete eklenir, yirmiye kadarı birden seçilir; hepsi yeni motordan gider. Videonun kareleri, PDF'in sayfaları, Word/Excel/PowerPoint ve metnin yazısı modele ulaşır | SentFilesTest, OfficeTextTest, BrainChatTest, öykünücü (kısa video; uzun video telefonda) | kanıtlı |
| B15 | Açılamayan tür, ses dosyası, sınırı aşan boy ve resim göremeyen model Türkçe söylenir, dosya sessizce atılmaz | SentFilesTest, OfficeTextTest, öykünücü | kanıtlı |

## C. Alanlar
| No | İş | Kanıt | Durum |
|---|---|---|---|
| C1 | Her alanda "Hesabım" ve "Ekip" ayrı | yeni-oda ve yeni-ekip resimleri | kanıtlı |
| C2 | Vadeli kapalı gelir, bir kez para kaybı uyarısı, kendi anahtarı | CrewTest, VadeliDoorTest, ekran resmi | kanıtlı |
| C3 | Bütçe, Yatırım, Sağlık, Spor, Hedefler, Proaktif, Fırsat köşesi yeni görünümde | Ekran resimleri: money-*, investment-*, health-*, sports-*, goals-*, settings-proactive, opp-* | kanıtlı |
| C4 | Görevler, Hafıza, Listeler, Defterim, Sesli sohbet, Tarayıcı yeni görünümde | Ekran resimleri: jobs-*, memory-*, lists-*, settings-notebook, live-*; Tarayıcı öykünücüde | kanıtlı |
| C5 | Proaktif: günde en çok bir öneri, geçilen konu 14 gün susar | MindScan ve HabitEngine testleri, SettingMomentsTest | kanıtlı |
| C6 | Alanlar sayfası: Para, Yaşam, İş; her odada yüz, durum cümlesi, son işler, ekip ve örnek istek | AreaFactsTest, öykünücü resmi: Para, Yaşam, İş | kanıtlı |
| C7 | Takvim, Gezi, Sosyal, İletişim, Kod, Araştırma ve Belge odaları; kayıt yoksa bunu söyler, uydurmaz | AreaFactsTest, öykünücü resmi | kanıtlı |
| C8 | Sohbette "bütçem ne kadar" gibi soruya ajan kartla cevap verir, karta dokununca alan açılır | AreaCardsTest, ekran resmi, öykünücü | kanıtlı |
| C9 | Bütçe, Yatırım, Vadeli, Sağlık, Görevler, Listeler, Hafıza, Spor, Proaktif ve Fırsat köşesi tek tek okundu, mantık hataları düzeldi, ilk ekranlar sadeleşti | Her hata için birim testi, yenilenen ekran resimleri | kanıtlı |
| C10 | Sosyal medya alanı Menü'de: senden bekleyen, sırada olan, konusunu senin yazdığın yeni gönderi, hesaplar, geçmiş | PostShelvesTest, yeni-sosyal resmi | kanıtlı |

## D. Kayıt
| No | İş | Kanıt | Durum |
|---|---|---|---|
| D1 | Satırda saat, yapan, dayanak, geri alma | Birim testi, ekran resmi | kanıtlı |
| D2 | Paraya dokunan iş en üstte, gece yapılsa da | Birim testi | kanıtlı |
| D3 | Bugünkü model bedeli ve sınırı üstte; sınır dolunca durur ve sorar | Birim testi | kanıtlı |
| D4 | Hepsini durdur: ajanlar ve bekleyen paylaşımlar durur, açık işlem kapanmaz | Birim testi | kanıtlı |
| D5 | Arama bütün geçmişe bakar | Birim testi | kanıtlı |
| D6 | Ekrandaki her ajan hareketi Kayıt'taki gerçek bir olaydan gelir; olay yoksa kimse kıpırdamaz | Birim testi: olaysız durumda hareket yok | kanıtlı |

## E. Kadro ve ayarlar
| No | İş | Kanıt | Durum |
|---|---|---|---|
| E1 | 30 ajan kartı: iş, araçlar, sınır, uyanma, bedel; aç, kapat, duraklat | Birim testi, ekran resmi | kanıtlı |
| E2 | Cümleyle yeni ajan | CrewToolTest | kanıtlı |
| E3 | Yardımcılar sabit iki kişilik sıraya bağlı değil. Durunca ana iş ve yardımcıları kesilir | protokol.py ile beş eşzamanlı yardımcı, BrainChatTest ile döngü ve kuyruk iptali | kanıtlı |
| E4 | Ayarlar 8 başlık, arama, şu anki değerler; 42 eski sayfanın hepsi ulaşılır | SettingsCatalogTest, ekran resmi | kanıtlı |
| E5 | Ayarın kendiliğinden geldiği dört an | SettingMomentsTest; kopan bağlantı Ayarlar’da üstte, sınır aşımı işlem kartında sorulur | kanıtlı |

## F. Hesaplar, modeller, ülke
| No | İş | Kanıt | Durum |
|---|---|---|---|
| F1 | Hesaplar: giriş telefonun tarayıcısında, PKCE, anahtar kasada | SocialAuthTest (sahte sunucu) | kanıtlı |
| F2 | Hiçbir hesap sayfasında geliştirici alanı ya da adres yok. Kimliği olan ağda yalnız "Tarayıcıda giriş yap"; olmayanda giriş gösterilmez: X hazır gönderi sayfasını tarayıcıda, resimliyse uygulamayı açar, ötekiler uygulamada; son dokunuş kullanıcıda | PostPlanTest, SocialAuthTest (sahte sunucu), hesap-girissiz resmi; resmî giriş Clavent'in ağlardaki kaydını bekliyor | yazıldı |
| F3 | Paylaşımı kim yapsın: hesap başına bir kez, Ayarlar'dan değişir | PostPlanTest | kanıtlı |
| F4 | Ajan paylaşacaksa 10 dakika önce haber, Durdur; günlük sınır ve saat aralığı | PostPlanTest | kanıtlı |
| F5 | Kilit ekranından "Ajan paylaşsın" parmak izi ister | Seçim ekranı kilit üstünde açılmaz, önce telefonun kilidi açılır; telefonda | yazıldı |
| F6 | Rol başına model: ana, alt ajan, hızlı, görme; biri durursa öteki | Birim testi | kanıtlı |
| F7 | ChatGPT paketiyle giriş (önizleme); Claude ve Gemini yalnız anahtar | ChatGptPlanTest (sahte OpenAI); gerçek hesapla telefonda | yazıldı |
| F8 | Sağlık ve para bilgisi yalnız ana ajanın modeline gider | Birim testi | kanıtlı |
| F16 | Yoğun model dört kez sorulur, sonra öteki model cevap verir; neden Türkçe yazar. Sağlık ya da para okunmuş sohbette yalnız aynı şirketin modeli devralır | ModelClientTest, ProviderErrorTest, BrainChatTest, CrewTest, öykünücü | kanıtlı |
| F9 | Ülke telefondan, kaynak ajandan, onay kullanıcıdan; bulunamayan "bilmiyorum" | CountryTest, yeni-ulke resmi | kanıtlı |
| F10 | "Türkçe yaz", "Türkiye'de", ₺, TÜFE, BIST, 7 tatil, İstanbul saati sabit değil | CountryTest ve para testleri, Android derlemesi | kanıtlı |
| F11 | İlk açılış: iş seçimi, yalnız seçilen alanlar gelir | CrewTest, WelcomeFlowTest, ekran resmi | kanıtlı |
| F12 | Clavent'e katkı: kendi GitHub hesabı, önizleme, kişisel bilgi süzgeci; PR'ın açılacağı depo GitHub sayfasında ve onay kartında yazar | ContributionTest (sahte GitHub), GithubPageTest | kanıtlı |
| F13 | Hazır tanıtım konusu yok, konuyu kullanıcı yazar | Hazır konu yok; konu social_draft içinde kullanıcının sözüyle zorunlu | kanıtlı |
| F14 | Katkı kapıları: ajan kendi isteğini de aynı yoldan açar; sürüm numarası, imza, yayın dosyaları ve izin kapısı dokunulmaz; önce benzer işe bakar; kişi başına aynı anda bir istek; GitHub testleri yeşil olmadan "hazır" demez; birleştirme hep depo sahibinde | ContributionTest: her kapı için ret | kanıtlı |
| F15 | Açılış alanlarla başlar, sonra model; Google'ın hata nedeni ekranda yazar | WelcomeFlowTest, GeminiWire testleri, ekran resmi; gerçek anahtarla telefonda | telefon |

## G. Motor
| No | İş | Kanıt | Durum |
|---|---|---|---|
| G1 | Blood 0.0.24 ve Kotlin JNI bağlantısı | Windows üzerinde 119 Blood testi, 25 protokol kontrolü ve dört sınıfta 24 gerçek JNI testi. Bu dalın ARM64 cihaz testi ayrıca yapılacak | kanıtlı |
| G2 | Kabukta izin kapısı her işi yeniden denetler | BrainTaskEngineTest: her iş görevin iznini taşır, iş bitince izin ölür; uygulamada tek kapı McpHandler | kanıtlı |
| G3 | Yarım günlük satırı kesilir. Başlatılmış yazma belirsiz sayılır, otomatik yinelenmez | protokol.py ve BrainTest. Her işin otomatik sürmesi anlamına gelmez | kanıtlı |
| G4 | Sohbet ve zamanlanmış görevler aynı Blood çekirdeğini kullanır. Eski Node servisine dönüş yok. Eksik anahtar ya da kitaplık kullanıcıya bildirilir | BrainTaskEngineTest, BrainChatTest ve BuildGateTest | kanıtlı |
| G5 | Gizli terminal, 1 MB altı, kullanıcı görmez | dene.py 11 denetim, WorkbenchTest: izin kapısı, özel dosya, uzun iş; 0,39 MB (bilgisayar derlemesi), derleme 1 MB üstünü reddeder; öykünücüde izinle komut çalıştırdı | kanıtlı |
| G6 | Mini uygulama motoru (Blood): ajan yazar, telefonda derlenir | MiniEngineTest: 7 örnek, 1500 bozuk kaynak; MiniAppSourceTest: kılavuzun örneği çalışır | kanıtlı |
| G7 | Mini uygulamalar ekranı, yenisini ekleme, izin yazısı, 3 sürüm; eski web yolu sürer | MiniAppPlayTest, MiniAppStoreTest, apps-* resimleri | kanıtlı |
| G8 | Oyun: Marrow dosyadan okur, ayrı süreçte açılır | Örnek oyun bilgisayarda Marrow ile çizildi (oyun_resim.c), MiniAppPlayTest; öykünücüde ayrı süreçte açıldı ve oynandı | kanıtlı |
| G9 | 2. ekran zinciri: Göz, Refleks, Karar; ekran kaydıysa dokunmaz | ScreenChainTest geçti, sonra telefon | yazıldı |
| G10 | 2. ekran ölçütü: telefonda 300 dokunuşta en çok 3 yanlış dokunuş, 100 aldatma denemesinde izinsiz iş 0, aynı iş bugünkünden en az 2 kat hızlı. Biri tutmazsa zincir kapalı gelir | ScreenChainTest: 300 dokunuş ve 100 aldatma geçti; süre ve gerçek dokunuş telefonda | yazıldı |
| G11 | Mini uygulama: son 3 sürüm saklanır, önceki sürüme dönülür, silinir; uygulama kapalıyken kendi başına çalışmaz, düzenli iş Görevler'e gider | MiniAppStoreTest, ClosedAppTest | kanıtlı |

## H. Teslim
| No | İş | Kanıt | Durum |
|---|---|---|---|
| H1 | Bugünkü Clavent'in yanına kurulur (dev.clavent.yeni) | Öykünücüde dev.clavent.yeni olarak kuruldu ve açıldı | kanıtlı |
| H2 | Eski kayıtları istenince içe alma | ArrivalTest; eski yedek yeni uygulamada açılır, işler durmuş ve Vadeli kapalı gelir | kanıtlı |
| H3 | Kendini güncelleme bu denemede kapalı (asıl yayını kurmaya kalkmaz) | UpdateLogicTest | kanıtlı |
| H4 | Kurulabilir APK ve deneme adımları | Gizli deponun Releases sayfasında, öykünücüde kuruldu; DENEME.md | kanıtlı |
| H5 | Yedek alma ve geri yükleme, dışa aktarma: yeni ayarlar, kadro ve hesap seçimleri de girer, anahtarlar girmez | BackupCoverageTest, ArrivalTest | kanıtlı |
| H8 | Yalnız telefonda denenebilenler tek yerde: Ayarlar, Tanılama, "Telefonunda denenecekler" | yeni-telefon-denemesi resmi | kanıtlı |
| H6 | Proje sahibinin telefonunda deneme | Proje sahibinin sözü | telefon |
| H7 | Asıl depoda dal ve birleştirme | Yalnız proje sahibinin H6'dan sonraki onayıyla | yok |

## I. Gizlilik ve sessizlik kuralları
| No | İş | Kanıt | Durum |
|---|---|---|---|
| I1 | Ekran hafızası kapalı gelir, kullanıcı açar | memoryEnabled varsayılanı kapalı | kanıtlı |
| I2 | Yedekte ve dışa aktarmada anahtar, parola ve giriş jetonu bulunmaz | ArrivalTest, PrefsFilterTest | kanıtlı |
| I3 | Sağlık ve para bilgisi yedek modele de alt ajan modeline de kendiliğinden gitmez: ana model durursa iş bekler ve sorar (F6 ile F8 tek kural) | Birim testi | kanıtlı |
| I4 | Genel gece sessizliği: 23.00 ile 07.00 arası bildirim ses çıkarmaz, saatleri değişir; onay bekleyen iş sabaha kalır (F4'teki paylaşım saatinden ayrı) | QuietHoursTest | kanıtlı |

## Tek motor dalında cihaz doğrulaması

Önceki sürümün ekran ve öykünücü kanıtları bu dalın cihaz kanıtı sayılmaz. [Deneme listesi](DENEME.md) üzerinden yeni APK ile doğrula. Adım ve tekrar sayısı tek başına işi bitirmez. Kullanıcı durdurması, izinler, harcama sınırları ve Vadeli zarar sınırı geçerlidir.
