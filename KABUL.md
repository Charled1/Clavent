# Clavent 2.0 kabul listesi

1 Ocak 2027 · [İncelenen kod](https://github.com/Charled1/clevent-yeni/tree/17b5134880b926812596578064b6a761da86b4ef) · [Test ve cihaz adımları](DENEME.md)

GitHub üzerinde 46 iş tamamlandı, 1 iş iptal edildi, 3 iş açık. Kutular son kullanıcı kabulü için ayrıldı. Son incelemede senaryoyu tekrarla, geçtiğinde kutuyu işaretle ve sürümü kaydet. Başarısız olursa ilgili işi yeniden aç. Yeni bir işi kapatırken satırı kanıtıyla birlikte tamamlananlara taşı.

Numaralar GitHub issue numaralarıdır. Her bağlantı özgün kabul koşullarını açar. Cihaz ve gerçek hesap kontrolleri bekliyor.

## Açık işler ve kalan kontroller

- [ ] [#1](https://github.com/Charled1/clevent-yeni/issues/1) **Yol haritası: telefon sürümü** — Telefon kısayolları, gerçek hesaplar ve ekran zinciri için #1 içindeki açık kutuları tamamla.
- [ ] [#46](https://github.com/Charled1/clevent-yeni/issues/46) **Boşta gereksiz uyandırmaları ve model çağrılarını kaldır** — Kısa Doze denemesinde su hatırlatıcısı ve hesapsız vadeli alarmı saptandı. Düzeltmeden sonra gece boyu ölçüm ve zamanlı görev denemesi gerekiyor.
- [ ] [#50](https://github.com/Charled1/clevent-yeni/issues/50) **Sol menüyü kaldır, modülleri uzman ajanlarla yönet ve manuel ayarları sadeleştir** — Sol çekmece kaldırıldı, dört sekme ve ekipler eklendi. 1.14.0 yükseltmesi, iki eşzamanlı oturum, süreç kesintisi ve ekran devri gerçek ARM64 telefonda geçti. Mum grafiği ve göstergeler Blood'da. Teknik ayarları alan ajanları yönetiyor (ADR-0131). 24 alanın istekten karta kadarki yolu `ModuleScenariosTest` ile deneniyor (ADR-0132). Bütün [çizim hesapları](docs/blood-grafik-envanteri.md) Blood'da. Bütçe planı, ajan kartı, 26 bağlantı, temiz kurulum ve kare süresi telefonda denendi. Proje sahibine kalan: gerçek anahtarla yükseltme, gerçek modelle bir iş ve gece ölçümü.

## Tamamlanan işler ve test kanıtları

- [ ] [#3](https://github.com/Charled1/clevent-yeni/issues/3) **Çalışan tura kullanıcı düzeltmesini ilet** — BrainChatTest · Araç sırasında düzeltme bir kez iletiliyor, eski çağrılar duruyor.
  - Araç çalışırken hedefi değiştir. Sonraki model adımı düzeltmeyi görsün, eski hedefe yeni işlem başlatılmasın ve düzeltme ikinci kez kuyruğa girmesin.
- [ ] [#4](https://github.com/Charled1/clevent-yeni/issues/4) **Başarısız adımdan sonra görev planını güncelle** — BrainChatTest ve TurnPlanTest · Başarısız ikinci adım değişiyor, biten adım korunuyor, yetki artışında onay gerekiyor.
  - Üç adımlı işte ikinci adımı engelle. Tamamlanan adım korunurken plan değişikliği gösterilsin ve genişleyen yetki için yeniden onay istensin.
- [ ] [#6](https://github.com/Charled1/clevent-yeni/issues/6) **Blood motorunda tamamlandı demeden önce sonucu doğrula** — TurnPlanTest · Çelişkili geri okumada başarı engelleniyor.
  - Başarılı görünen fakat hedef durumu değiştirmeyen sahte araçla dene. Sonuç doğrulanamadı olarak kaydedilsin ve kullanıcıya başarı bildirilmesin.
- [ ] [#7](https://github.com/Charled1/clevent-yeni/issues/7) **Farklı araçlarla aynı çıkmaza giren ajanı durdur** — TurnPlanTest · Değişmeyen iki araç döngüsü duruyor, değişen ekranlar ilerliyor.
  - İki araçla aynı değişmeyen duruma dönüşü tekrarla. Döngü durdurulsun, farklı ekranlarda ilerleyen geçerli akış kesilmesin.
- [ ] [#8](https://github.com/Charled1/clevent-yeni/issues/8) **Acil görevleri bekleyen işlerin önüne al** — TaskQueueTest · Acil işler çalışan işi kesmeden kendi sıralarında öne geçiyor.
  - Bekleyen iki normal işin ardından acil iş ekle. İlk boşlukta acil iş başlasın, eşit öncelikte sıra korunsun ve çalışan yazma yarıda kesilmesin.
- [ ] [#9](https://github.com/Charled1/clevent-yeni/issues/9) **Geçmiş başarıya göre çalışma yöntemi öner** — LessonRestartTest · Benzer görevde geçmiş başarıya göre izinli yöntem öneriliyor, sayılar hafızada görünüyor.
  - Aynı görevde iki yöntemin farklı başarı geçmişini kaydet. Benzer istekte uygun olan önerilsin ve kullanıcı önerinin dayanağını görebilsin.
- [ ] [#10](https://github.com/Charled1/clevent-yeni/issues/10) **Kaydedilen hata derslerini Blood oturumlarında uygula** — LessonRestartTest · Diskten tekrar yüklenen ders uygulanıyor, unutulan ders eleniyor.
  - Bir araç hatasından ders kaydet. Uygulamayı yeniden açınca benzer görevde ders kullanılsın, silinen ders tekrar uygulanmasın.
- [ ] [#11](https://github.com/Charled1/clevent-yeni/issues/11) **Uygulamaya özgü işlem yollarını hatırla** — NavPathsTest · Aynı isimli yollar uygulamaya ve sürüme göre ayrılıyor.
  - İki uygulamada aynı isimli farklı akışları öğret. Birinin adımları diğerine taşınmasın ve eski sürümün yolu doğrulanmadan çalışmasın.
- [ ] [#12](https://github.com/Charled1/clevent-yeni/issues/12) **Kişi, olay, belge ve görev kayıtlarını ilişkilendir** — ExplicitMemoryToolsTest · Aynı adlı kişiler kimlikle ayrılıyor, kaldırılan bağlantı sorgudan çıkıyor.
  - Aynı isimli iki örnek kişiden yalnız doğru olanın belgesini göreve bağla. Bağlantı kaldırıldığında sorguda görünmesin.
- [ ] [#13](https://github.com/Charled1/clevent-yeni/issues/13) **Tekrarlanan başarılı görevden beceri taslağı çıkar** — LessonRestartTest · Tekrarlanan izinli okumalardan özel değer içermeyen tek pasif taslak çıkıyor.
  - Aynı işin farklı girdilerle başarılı tekrarlarından tek bir parametreli taslak öner. Özel değerleri saklama ve kullanıcı etkinleştirmeden çalıştırma.
- [ ] [#15](https://github.com/Charled1/clevent-yeni/issues/15) **Eski ve çelişen hafıza kayıtlarını gözden geçir** — MemoryQualityTest · Çelişen tercihte kullanıcı düzeltmesi korunuyor, onay isteniyor.
  - Bir eski ve bir güncel tercih ekle. Çelişki gerekçesi gösterilsin ve kullanıcı tarafından düzeltilmiş bilgi onaysız değişmesin.
- [ ] [#18](https://github.com/Charled1/clevent-yeni/issues/18) **Uygulama içi ekran geçişlerini haritala** — NavPathsTest · Ortak ekran tek düğüm oluyor, harita silinince rotalar kalıyor.
  - İki farklı yoldan aynı ekrana ulaş. Ortak hedef tek düğüm olarak tanınsın ve kullanıcı ilgili uygulamanın haritasını silebilsin.
- [ ] [#20](https://github.com/Charled1/clevent-yeni/issues/20) **Arayüz değişince kayıtlı yolu yeniden doğrula** — NavPathsTest ve NavReplayerTest · Belirsiz hedefte dokunma duruyor, onaylanan yeni hedef saklanıyor.
  - Örnek bir düğmeyi taşı ve benzer ikinci düğme ekle. Belirsizlikte dokunma yapılmasın, kullanıcının doğruladığı düzeltme sonraki denemede hatırlansın.
- [ ] [#21](https://github.com/Charled1/clevent-yeni/issues/21) **Kullanıcı telefonu devralınca ajan dokunuşlarını durdur** — ScreenHandoverTest · Devirde eski dokunuşlar düşüyor, devam için yeni ekran okuması gerekiyor.
  - Arka plan görevi ekranı kullanırken kullanıcı devralsın. Bekleyen dokunuşlar uygulanmasın ve devam kararı verilince güncel ekran yeniden okunsun.
- [ ] [#22](https://github.com/Charled1/clevent-yeni/issues/22) **Önemli bildirimlerden görev öner** — FollowUpTest · Tekrarlanan bildirim tek öneri oluyor, ret yeniden açılışta korunuyor.
  - Aynı örnek bildirimi iki kez ve farklı önemlerde başka bildirimlerle gönder. Tek görev önerisi oluşsun, reddedilen öneri yeniden kurulmasın.
- [ ] [#24](https://github.com/Charled1/clevent-yeni/issues/24) **Yardımcı ajanlar arasında yetki sınırlarıyla soru ve yanıt ilet** — TurnTeamTest · Aynı turda soru ve yanıt paylaşımı izin, tekrar ve süre sınırlarıyla korunuyor.
  - İki yardımcı aynı iş için soru ve yanıt paylaşsın. Başka oturumdan erişim engellensin, mesaj zinciri süre ve tekrar sınırında dursun.
- [ ] [#26](https://github.com/Charled1/clevent-yeni/issues/26) **Ekip üyeleri için ortak görev alanı oluştur** — TurnTeamTest · Eski sürüm çakışması bildiriliyor, geçmiş korunuyor ve ayrı ekip erişemiyor.
  - İki yardımcı aynı kaydın farklı sürümlerini yazsın. Çakışma görünür olsun, veri kaybolmasın ve başka ekip erişemesin.
- [ ] [#27](https://github.com/Charled1/clevent-yeni/issues/27) **Ajan başarısını görev türüne göre ölç** — AgentPerformanceTest ve AgentPerformanceCardTest · Uzman ve görev türü ayrılıyor, iptal sayılmıyor, az örnek belirtiliyor.
  - İki uzmanın farklı alanlardaki doğrulanmış sonuçlarını ayrı göster. Az örnekli uzman için belirsizliği belirt ve iptal edilen işleri başarısızlık sayma.
- [ ] [#31](https://github.com/Charled1/clevent-yeni/issues/31) **Model seçerken zorluk, maliyet ve başarıyı birlikte değerlendir** — RouteAdviceTest · Basit ve zor istekte maliyet, son başarı, sabitleme ve veri kısıtları değerlendiriliyor.
  - Aynı izinlerle kolay ve zor iki örnekte model kararını gerekçesiyle göster. Kullanıcının sabitlediği modele ve veri kısıtlarına uy.
- [ ] [#38](https://github.com/Charled1/clevent-yeni/issues/38) **Düşünme seviyesini görevin zorluğuna göre seç** — RouteAdviceTest · Basit ve zor istekte desteklenen düşünme seviyesi seçiliyor, sabit seçim korunuyor.
  - Destekleyen modelde basit ve karmaşık örneklere uygun seviye seç. Kullanıcının sabit ayarı korunsun, desteklemeyen modele geçersiz parametre gönderilmesin.
- [ ] [#41](https://github.com/Charled1/clevent-yeni/issues/41) **API belgesinden doğrulanabilir bağlantı taslağı üret** — SiteApiToolsTest · Örnek OpenAPI JSON belgesinden adres, parametre ve yetki okunuyor, eksikler soruluyor. Bağlantı açılmıyor.
  - Örnek bir API belgesinden adres, parametre ve izinleri çıkar. Eksik alanlarda soru sor, onay almadan bağlantıyı etkinleştirme.

- [ ] [#23](https://github.com/Charled1/clevent-yeni/issues/23) **Görevin kapsamına göre uzman ekibi kur** — BrainChatTest · Tek istekte yardımcı açılmadı. Araştırma ve yazımda iki uzman çalıştı. TurnTeam aynı anda üç yardımcıya izin veriyor.
  - Tek adımlı işi gereksiz yardımcı açmadan, farklı uzmanlık isteyen işi uygun ekiple tamamla. Eşzamanlı ajan sınırı korunsun.

- [ ] [#25](https://github.com/Charled1/clevent-yeni/issues/25) **Kritik sonuçları bağımsız bir denetçiye doğrulat** — BrainChatTest · Denetçi doğrulanmamış başarı iddiasını reddetti. Özel metin ve işlem araçları denetçiye verilmedi.
  - Yanlış tamamlanma iddiası içeren örnek işte denetçi kanıtı kontrol edip uyuşmazlığı bildirsin. Kendisi dış işlem yapamasın.

- [ ] [#33](https://github.com/Charled1/clevent-yeni/issues/33) **Yedek modele geçerken araç sonucunu ve işlem sınırını koru** — ChatDshRunFailoverTest · Araç başlatma veya sonuç olayından sonraki sağlayıcı hatasında ikinci sağlayıcıya istek gitmedi.
  - Araç işlemi ile sonuç kaydı arasında sağlayıcı bağlantısını kes. Yedek aynı işlemi yeniden başlatmasın ve hassas veri izinsiz aktarılmasın.

- [ ] [#34](https://github.com/Charled1/clevent-yeni/issues/34) **Uzun sohbetlerde kullanıcı sınırlarını ve açık planı koru** — BrainDeskTest ve TurnPlanTest · Üç özet ve bir boş yanıt sonrasında çalışma kaydı korundu.
  - Üç özetleme ve bir boş özet yanıtı sonrasında son istek, yasaklar, açık adımlar ve doğrulanmış sonuçlar korunsun.

- [ ] [#35](https://github.com/Charled1/clevent-yeni/issues/35) **Tekrarlanan güvenli sorguların maliyetini önbellekle azalt** — SiteApiFlowTest ve MemoryQualityTest · Tekrarlanan okuma ağ çağrısı yapmadı. Kaynak, alan, hesap ve izin değişimleri önbellekten ayrıldı.
  - Aynı izinli okuma iki kez istendiğinde çağrı sayısını ölç. Kaynak veya yetki değişince eski yanıt kullanılmasın ve başka hesapla paylaşılmasın.

- [ ] [#47](https://github.com/Charled1/clevent-yeni/issues/47) **Telefon ısınınca ağır arka plan işlerini ertele** — BrainTaskEngineTest ve TaskStartGateTest · Aktif iş güvenli adımda bekledi, soğuyunca tek kez ilerledi. Sensörsüz geçiş sınandı.
  - Isı durumunu testte yükseltip normale döndür. Ağır iş güvenli noktada beklesin, soğuyunca bir kez devam etsin. Sensör desteği olmayan cihazda uygulama çalışsın.

- [ ] [#16](https://github.com/Charled1/clevent-yeni/issues/16) **Öğrenilen bilginin kaynağını ve değişiklik geçmişini göster** — MemoryQualityTest · Öneri düzeltildikten sonra kaynak kimliği ve zaman korunuyor. Hafıza ekranından yeni kayıtların sohbetine veya kaynak görev metnine dönülebilir.
  - Bir öneriyi kaydet, düzelt ve kaynağına dön. Kullanıcı ne zaman ve hangi gerekçeyle değiştiğini görebilsin.

- [ ] [#39](https://github.com/Charled1/clevent-yeni/issues/39) **Yarım kalan işleri tek yerde topla ve hatırlat** — TurnInFlightStoreTest · Yeniden açılışta yarım sohbetler bir kez listeleniyor, tamamlanan, etkin ve ertelenen işler eleniyor.
  - Sohbeti yarıda kapatıp yeniden aç. Bekleyen iş bir kez gösterilsin. Tamamlanan veya ertelenen iş vaktinden önce hatırlatılmasın.

- [ ] [#48](https://github.com/Charled1/clevent-yeni/issues/48) **Bellek baskısı altında boş bileşenleri serbest bırak** — ChatTurnResourcesTest · Robolectric bellek baskısında önbellek yeniden dolduruldu, etkin sohbet ve onay korundu. SiteApiFlowTest serbest bırakılan satırları ölçtü.
  - Bellek baskısını taklit et. Kullanılmayan bileşenlerin bırakıldığını ölç, etkin sohbet ve bekleyen onay kaybolmasın.

- [ ] [#29](https://github.com/Charled1/clevent-yeni/issues/29) **Her ajan için ayrı harcama sınırı uygula** — TurnTeamTest · İki yardımcının ayrı harcama eşikleri ile ekip toplamı sınandı. Eşik sonraki isteği keser, başlamış çağrıyı iptal etmez.
  - İki yardımcı aynı anda çalışırken birinin tavanını doldur. O yardımcının yeni isteği durdurulsun, diğerinin ve ekibin toplam sınırı korunsun.

- [ ] [#37](https://github.com/Charled1/clevent-yeni/issues/37) **İşe başlamadan tahmini maliyet aralığını göster** — RouteAdviceTest ve BrainChatTest · Uzman ve tekrar içeren aralık ile bildirilen USD tutarı sohbet ekranına taşındı. Fiyat yoksa sonuç bilinmiyor kalıyor.
  - Örnek fiyatlarla ana model, yardımcılar ve beklenen tekrarları hesaba kat. Fiyat bilinmiyorsa sıfır gösterme. Sonuçta tahmin ve gerçekleşen tutar karşılaştırılabilsin.

- [ ] [#28](https://github.com/Charled1/clevent-yeni/issues/28) **Kritik yanıtı farklı bir modelle denetle** — BrainChatTest · Ana iddia ve gerekçesi ile karşı görüş birlikte araç sonucunda. İkinci modele yalnız tamamlanma iddiası ve kapalı kanıt durumu gönderildi.
  - İki modelin farklı sonuca ulaştığı örnekte gerekçeleri göster. İzin verilmeyen veri diğer modele gönderilmesin.

- [ ] [#36](https://github.com/Charled1/clevent-yeni/issues/36) **Öğrenilen basit görevleri model çağırmadan yürüt** — NavReplayerTest · /route doğrudan yerel yürütmeyi kullanır. Değişmiş ekranda aynı etiket olsa da dokunulmadı. Ön ekran imzası olmayan eski dokunma yolları yeniden öğretilmeli.
  - Onaylı sabit akışta model çağrısı sayısı sıfır olsun. Ekran veya hedef değişirse işlem dursun, onay kuralları korunsun.

- [ ] [#49](https://github.com/Charled1/clevent-yeni/issues/49) **Veri türüne göre hangi modele aktarım yapılacağını yönet** — BrainChatTest ve RouteAdviceTest · Hassas araç okumasının sağlayıcısı yeniden açılış ve dallanma sonrasında korunuyor. Yedek ve yardımcı geçişlerinde izinli sağlayıcı denetleniyor. Eski etiketlenmemiş sohbetlere geriye dönük sınıflama yapılmadı.
  - Örnek hassas kaydı ana model, yedek ve yardımcı yollarında dene. İzin verilmeyen hedefe veri gitmesin ve engel nedeni özel içeriği kaydetmeden gösterilsin.

- [ ] [#14](https://github.com/Charled1/clevent-yeni/issues/14) **Bozulan beceriyi düzelterek yeniden sına** — SkillDraftsTest ve SkillReaderTest · Bildirimli giriş alanlarında eski imzayı bozan değişiklik reddedildi. Uyumlu düzeltme eski ve yeni girdilerle çalıştı. Doğal dil yönergelerinin anlamı otomatik sınanmaz.
  - Bir örnek becerinin girdisini değiştir. Düzeltme taslağı eski ve yeni örneklerde sınansın, başarısız taslak etkin sürümü değiştirmesin.

- [ ] [#17](https://github.com/Charled1/clevent-yeni/issues/17) **Unutulan bilginin türetilmiş kayıtlardan geri gelmesini önle** — MemoryQualityTest · Unutulan kaydın sözcükleri arama, eski özet ve yeni özette filtreleniyor. Kaynak kayıtlar, yedekler, farklı ifadeler ve 180 günlük süre uyarıda belirtiliyor.
  - Örnek bilgiyi unut komutuyla kaldır. Yeniden açma, arama ve özetleme sonrasında geri gelmesin. Eski yedekler gibi kapsam dışı kopyalar açıkça belirtilsin.

- [ ] [#40](https://github.com/Charled1/clevent-yeni/issues/40) **Bildirim zamanını kullanıcının geri bildirimine göre ayarla** — NotifyPolicyTest · Aynı saatte üç ayrı gün ertelenen öneriler sonraki uygun yayına kalıyor. Sessiz saatler ve kapalı bildirim ayarı korunuyor.
  - Belirli saatlerde sürekli ertelenen önerileri daha uygun zamana al. Kullanıcının sessiz saatlerini ve açık bildirim tercihlerini koru.

- [ ] [#2](https://github.com/Charled1/clevent-yeni/issues/2) **Süreç kesilince güvenli adımdan devam et** — Android 14 emülatörde iki ayrı süreç kesintisi geçti. Örnek okuma bileti tek kullanımlı kaldı. Belirsiz gönderim yeni süreçte yeniden onay istedi.
  - Bir okuma ve bir gönderme sırasında süreci ayrı ayrı kapat. Okuma sürsün, sonucu belirsiz gönderme yeniden doğrulanmadan tekrarlanmasın. Aynı işi yeni oturumda da dene.

- [ ] [#42](https://github.com/Charled1/clevent-yeni/issues/42) **Becerileri dosyayla paylaş ve kaynağını inceleyerek kur** — Android 16 telefondan Android 14 emülatöre SKILL.md aktarıldı. Önizleme kaynak, sürüm ve izinleri korudu. Taslak etkinleşmedi.
  - Kendi sunucumuz olmadan bir beceriyi dışa aktar ve ikinci cihazda önizle. Kaynak, sürüm ve istenen izinler gösterilsin. Onaysız etkinleşmesin.

- [ ] [#43](https://github.com/Charled1/clevent-yeni/issues/43) **Telefondan eşleştirilmiş bilgisayara görev devret** — Telefonun beklemedeki örnek işi sonraki süreçte yerel bilgisayara elle yeniden gönderildi ve makbuz döndü.
  - Kullanıcının kendi bilgisayarına izinli deneme işi gönder. Kalıcı teslim onayı ve sonuç telefona dönsün. Bilgisayar kapalıysa iş beklemede görünsün. Bulut gerektirmesin.

- [ ] [#44](https://github.com/Charled1/clevent-yeni/issues/44) **Yarım görevi eşleştirilmiş başka cihazda sürdür** — Devirden sonra telefon bağlantısı kesildi. İkinci cihazın yinelenen kaydı tek kaldı, eski sahip reddedildi.
  - Aynı kullanıcının iki cihazında bağlantıyı devir sırasında kes. Tek cihaz işi sürdürsün ve aynı yazma iki kez yapılmasın. Bulut gerektirmesin.

- [ ] [#45](https://github.com/Charled1/clevent-yeni/issues/45) **Eşleştirilmiş cihazlarda ortak dosya sürümlerini yönet** — İki çevrimdışı örnek dosya yerel köprüde eşitlendi. Çakışma ve sürüm seçimi Android testinden doğrulandı.
  - İki cihaz çevrimdışıyken aynı dosyayı değiştir. Yeniden bağlanınca iki sürüm korunsun, kullanıcı seçimiyle eski sürüme dönülebilsin. Merkezi sunucu gerektirmesin.

- [ ] [#5](https://github.com/Charled1/clevent-yeni/issues/5) **Başarısız araç için güvenli alternatif seç** — Web aramasında 503 sonrası izinli alternatif, 403 sonrası durma, iki hata ve ekran okumasında OCR yakalama hatası sınandı. Parola ve korumalı ekran sınırları korundu.
  - Okuma aracını erişilemez yap. İzinli alternatifle devam edilsin, alternatif de başarısızsa neden açıklansın. Yetki reddi başka araçla aşılmasın.

- [ ] [#30](https://github.com/Charled1/clevent-yeni/issues/30) **Hata, iptal ve ekran erişimini ajanlar arasında yalıt** — Gerçek Blood ile aynı çağrı kimliğini kullanan üç oturumdan biri iptal edildi. Diğer ikisi tamamlandı. Ortak ekran kilidi ve iptal sonrası devir sınandı.
  - İki sohbet ve bir arka plan işi çalıştır. Biri iptal olduğunda diğerleri sürsün, geç sonuç yanlış oturuma gitmesin ve ekranı tek ajan kullansın.

- [ ] [#19](https://github.com/Charled1/clevent-yeni/issues/19) **Kullanıcının gösterdiği işlemi beceri taslağına dönüştür** — Telefonda sentetik kayıt, Android 14 emülatörde gerçek erişilebilirlik olayları denendi. Düzenlenebilir alan ve durdurma sonrası olay kayda girmedi. Taslak çalışmadı.
  - Kullanıcının açıkça başlattığı örnek gösterimi kaydet. Hassas alanlar dışarıda kalsın, durdurma anında kayıt bitsin ve taslak onaysız çalışmasın.

## İptal edilenler

- [#32](https://github.com/Charled1/clevent-yeni/issues/32) Kullanıcı kararıyla kapatıldı. Mevcut yerel komutlar korundu.
