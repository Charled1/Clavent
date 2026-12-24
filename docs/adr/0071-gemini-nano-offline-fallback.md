# ADR-0071: Gemini Nano çevrimdışı son yedeği (yalnızca sohbet metni)

Tarih: 2026-12-14 · Durum: **kabul edildi** (ROADMAP "Telefondaki model (Gemini Nano) ağ yokken basit metin için son yedek (P2)")

## Bağlam
- `com.google.mlkit:genai-prompt:1.0.0-beta4` bağımlılığı `:app` içinde 2026'dan beri var; gerekçesi
  teşhis ekranındaki Nano probe'u (`diag/NanoProbe.kt`: durum, indirme, hız testi) idi ve build
  yorumunda "ADR-0013 pending" yazıyordu — ADR-0013 ise ekran belleğidir, bu bağımlılığın ADR'si
  hiç olmadı. Bu ADR o boşluğu kapatır; bağımlılık yeni değildir, sürümü de değişmez.
- Beta durumu: ML Kit GenAI Prompt hâlâ `1.0.0-beta4`. API yüzeyi yalnızca probe'un zaten kullandığı
  `Generation.getClient()` / `checkStatus` / `warmup` / `generateContentStream` çağrılarıdır; beta
  kırılması olursa tek dokunulacak yer `MlKitNanoTextModel` adaptörüdür.
- Cihaz desteği AICore üzerinden gelir: model telefonda indirili değilse durum DOWNLOADABLE,
  desteklemeyen telefonda UNAVAILABLE döner. Play Services'siz bir yol yoktur — AICore, Pixel ve
  Samsung cihazlarında ön yüklü/güncellenebilir sistem bileşenidir; bu yüzden özellik "Nano hazırsa"
  koşuluna bağlıdır ve hazır değilse ayar satırı bile gösterilmez, sohbet eski çevrimdışı
  davranışını (park bildirimi) aynen sürdürür.

## Karar
- **Kapsam — yalnızca düz metin sohbet:** Ağ yokken (ConnectivityManager üzerinden doğrulanmış
  çevrimdışı; anahtar/kota sorunu değil), birincil rota ve yedek zincirinin tamamı ulaşılamazken ve
  Nano cihazda hazırsa, kullanıcının düz metin mesajı Nano ile yanıtlanır. Yanıtın araç erişimi
  yoktur; telefon işlemi yapamaz, otomasyon tetikleyemez. Mesaj araç gerektiriyorsa Nano'nun bunu
  güvenilir biçimde bilmesi beklenemez — yanıtın "çevrimdışı ve sınırlı" etiketiyle sunulması kabul
  edilir; kullanıcı çevrimiçi olunca aynı mesajı yeniden sorabilir.
- **Görevler asla:** Zamanlanmış görevler ve otomasyonlar bu yedeği kullanmaz; çevrimdışıyken
  eskisi gibi başarısız olurlar. Karar saf fonksiyonu `isTaskTurn` girdisini her zaman reddeder ve
  kablo yalnızca `ChatSession` sohbet turuna bağlanır; `TaskRunner`/`TaskEngine` yollarına dokunulmaz.
- **Gizlilik:** Prompt cihazdan çıkmaz — istek AICore'a gider, ağ çağrısı yoktur; bu, çevrimdışı
  koşulunun zaten gerektirdiği bir özelliktir. Prompt ve yanıt içeriği loglanmaz (yalnızca "çevrimdışı
  yedek yanıtladı" türünde içeriksiz bir teşhis satırı).
- **Etiket:** Yanıt, "*Telefondaki model · çevrimdışı / On-device model · offline*" başlığıyla
  aynı mesajda sunulur; sınırlı ve çevrimdışı olduğu, mesajın bağlamından kopmadan görünür.
- **Ayar:** "Çevrimdışıyken telefondaki modeli kullan" anahtarı varsayılan **açık**; Model
  hizmetleri sayfasında, yedek zincirinin yanında tek Stitch switch satırı olarak durur ve yalnızca
  Nano cihazda hazırsa gösterilir.
- **Yapı:** Saf karar (`OfflineFallback.shouldUse`: ağ, Nano hazır, ayar, görev turu) + zaman
  aşımlı koşucu (`OfflineFallbackRunner`) + ML Kit adaptörü (`MlKitNanoTextModel`, arayüz arkasında)
  yeni dosyada; `ChatSession` tek noktadan, satır sayısı nötr bir çağrıyla bağlanır. Kablolu tur
  başlamadan önce sohbetin kimlik bilgisi/yedek seçimi yine çalışır: anahtar yoksa yedek de yoksa
  blok bildirimi kalır, Nano anahtar sorununun yerine geçmez.

## Reddedilen / ertelenen
- **Araç isteyen mesajları sezme:** Karmaşık bir sınıflandırıcı olmadan "bu mesaj araç gerektirir"
  kararı güvenilir değildir; yanlış sınıflandırma, yanıtlanabilecek düz metni de susturur. Etiketli
  sınırlı yanıt bunun yerine kabul edildi.
- **Nano'yu görev/otomasyon yedeği yapmak:** Görevler araç ve telefon eylemi gerektirir; araçsız
  metin modelinin bunları "başarmış" gibi görünmesi yanlış güven üretir. Kapsam sohbetle sınırlı.
- **Model indirmesini bu özellikten başlatma:** İndirme ağ ister ve probe ekranında zaten vardır;
  çevrimdışı yedek hazır modeli kullanır, indirmez.
