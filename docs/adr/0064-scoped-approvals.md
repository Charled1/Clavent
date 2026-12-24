# ADR-0064: Ölçekli onaylar (kapsamlı izin, süre, iptal ve denetim)

Tarih: 2026-12-12 · Durum: **kabul** (kullanıcı kararları 2026-12-12)

## Bağlam

Persona çalışmasında 10 kişiden 8'i onay yorgunluğunu en büyük günlük dert olarak söyledi
(`reports/persona-2026-12-13/deneyim/00-OZET.md` §2.2, 8/10). P0 listesindeki iş: P0-17
(`reports/iyilestirme/01-p0-is-listesi.md` §P0-17). Güvenlik doğru; ergonomi eksik.

Bugün onayı etkileyen parçalar:

- **Mod:** Sor (`WorkMode.ASK`) ve Otonom (`WorkMode.AUTONOMOUS`); ayrıca kalıcı **Tam onay**
  (`ApprovalCenter.fullActive`). `AutoPolicy` otonomda nelerin otomatik olacağını sınırlar
  (`NEVER_AUTO`, `MAX_AUTO_MS = 30 dk`).
- **Kartlar:** `ApprovalCenter.ask` bir karar merdiveni işletir. `TaskCalls` işaretleri kartın kimden
  geldiğini söyler: `AlwaysAsk` (hiçbir mod atlayamaz), `Outward` (dışarı giden; otonomda kart),
  `UserOnly` (yalnız kullanıcı), `ChatTurn`, `Grant` (görev allow-list'i).
- **Sessiz pencere:** `ApprovalQuiet` yalnız 10 dakikalık tek pencere; yalnız `ApprovalLook.quietable`
  türlerinde (MESSAGE, SCREEN) ve `AlwaysAsk` olmayan kartlarda çalışır. Sohbet değişince biter.
- **Uygulama matrisi (ADR-0051):** uygulama başına OKU / DOKUN / GÖNDER için izinli · sor · kapalı ve
  süre (her zaman · oturum · 1 saat). Yalnız kısıtlar, asla gevşetmez; GÖNDER için "izinli" sunulmaz.
- **Bağlı onay:** `BoundApproval` bir onayın tek hedefe, tek uygulamaya bağlı olduğunu doğrular; kart
  açıkken ekran değişirse işlem yapılmaz.
- **Dışarı giden ve güvenilmeyen metin:** `OutwardApproval.ask` gönderim/dokunmayı `Outward` ile
  işaretler. Konektör adımı bildirim metni taşıyorsa `Connectors.dispatch` + `McpHandler.askUntrustedStep`
  onayı `AlwaysAsk` içinde ister.
- **Denetim:** kararlar `AuditLog` / `TaskCalls.audit` ile cihazda satır satır yazılır.

Eksik olan: izin **kapsamı**. Kullanıcı bir kez "evet" deyince bu cevap yalnız o çağrı için geçerli;
aynı uygulamada tekrarlanan aynı iş için tekrar tekrar soruluyor. Sessiz pencere bunu tür bazında ve
10 dakikayla sınırlıyor; uygulama, görev veya alıcı başına kapsam yok ve verilen izin görünür bir listede
iptal edilemiyor.

## Karar

### 1. Kavram: "izin" (grant) ayrı bir katmandır

İzin, kullanıcının **bir karta verdiği cevaptan** doğan, dar kapsamlı ve (türüne göre) süreli bir kayıttır.
Bir mod değildir; Tam onay yerine geçmez ve hardline'ı hiç görmez (hardline ondan önce çalışır).

Kapsam anahtarı üç parçadan oluşur:

`scopeKey = araç (normalize) + uygulama paketi + hedef/alıcı parmak izi (varsa)`

- **Araç:** `mcp__phone__x` ile `x` aynı ada normalize edilir (`TaskCalls.Grant.allows` deseni).
- **Uygulama:** ön plandaki paket (`DeviceGuard.foregroundApp`), araç argümanından **değil**. Böylece model
  paketi değiştiremez. Ekran eylemi olmayan araçlarda paket boştur.
- **Hedef/alıcı:** yalnız yapılandırılmış ve doğrulanabilir bir alandan (ör. kişi defterinden çözülmüş kişi
  kimliği + numara parmak izi). Ekran metninden, bildirim metninden veya modelin serbest metninden
  türetilmez. Kimlik doğrulanamıyorsa hedef `null` olur ve hedefe bağlı kapsam **sunulmaz**.
  Alıcı izni ada değil **numara parmak izine** bağlanır: kişi defterindeki numara değişirse anahtar değişir
  ve yeniden kart çıkar.

### 2. Kapsam türleri

| Kapsam | Anahtar | Süre | Nerede sunulur |
|---|---|---|---|
| **Yalnız bu sefer** | yok (bugünkü davranış) | çağrı | Her kart |
| **Bu görev boyunca** | görev/tur kimliği + araç + uygulama (+ aynı alıcı) | Görev/tur bitince; sert tavan 30 dk | Sessizleştirilebilir türler; dışa gönderimde yalnız aynı alıcıya |
| **Bu uygulama için 1 saat** | uygulama + eylem sınıfı (OKU / DOKUN / GÖNDER) | 60 dk | MESSAGE, SCREEN ve GÖNDER; para/kilit/sistem yok |
| **Bu kişiye her zaman** | uygulama + doğrulanmış alıcı parmak izi | süresiz (iptale kadar) | Yalnız alıcı kimliği doğrulanabiliyorsa |

- "Bu görev boyunca" görev sonunda kendiliğinden ölür; uygulama süreci yeniden başlarsa da ölür (bellekte).
- "1 saat" ve "Bu kişiye her zaman" `SharedPreferences` içinde JSON olarak yaşar (`AppAccessStore` deseni;
  Room migration yok). Bitiş zamanı mutlak saatle tutulur; geçen süre monoton sayaçla da sınırlanır.
  Bu iki izin türü **Tam onay aç/kapasından ve cihaz yeniden başlatmadan etkilenmez**; süresi dolunca veya
  iptal edilince biter.
- "Bu kişiye her zaman" süresizdir; listede kalan süre yerine "süresiz" görünür ve tek dokunuşla iptal edilir.
- Aynı kapsam anahtarına ikinci kez izin verilirse süre uzatılmaz; en geç bitiş kazanır (kısa olan). Süresiz
  izin zaten süresizdir; ikinci cevap yalnız audit'e yazılır.

### 3. Kart seçenekleri

Kartta tek birincil eylem **[Onayla]**; yanında kapsam çipi (varsayılan **"Yalnız bu sefer"**):

`Yalnız bu sefer · Bu görev boyunca · Bu uygulama için 1 saat · Bu kişiye her zaman`

- Seçenekler yalnız §4'teki koşullar sağlanıyorsa görünür; "Bu kişiye her zaman" ancak alıcı kimliği
  doğrulanabiliyorsa listelenir. Sağlanmayan seçenek hiç gösterilmez.
- [Reddet] ikincil eylemdir; hiçbir izin yaratmaz ve mevcut izni genişletmez.
- Kart her zaman neyin izinlendiğini tek satırda yazar: `Kapsam: WhatsApp · gönder · Ayşe (+90 5** *** 42)`.
  Belirsiz ifade yok; hedef yoksa hedef yazılmaz.
- Model kapsam seçemez: seçenekler yalnız kullanıcı arayüzünde; araç çağrısı hangi kapsamı istediğini
  söyleyemez. İzni yalnız kullanıcının dokunuşu yaratır.

### 4. İzin ne zaman kartı cevaplayabilir

İzin, aşağıdakilerin **hepsi** doğruysa kartı cevaplar:

1. **Zorunlu kart değil:** Hardline/DANGEROUS, `AlwaysAsk` (kayıtlı "her zaman sor", konektörün bildirim
   metni taşıyan adımı, güvenilmeyen metinden türeyen argüman), `UserOnly`, `AppAccess.OFF` ve
   para/kilit/sistem türleri hariç.
2. **Tür uygun:** MESSAGE, SCREEN veya GÖNDER; para, kilit ve sistem türleri hiçbir izne konu olmaz.
3. **Kapsam eşleşir:** `scopeKey` birebir aynı; hedef varsa alıcı parmak izi de aynı.
4. **İzin canlı:** süresi dolmamış ve iptal edilmemiş. Kart açıkken iptal edildiyse cevaptan sonra yeniden
   kontrol edilir (`PolicyEngine.grantIsLive` deseni); iptal edilen izinle çalışmaz.
5. **Yeni alıcı istisnası:** "1 saat" uygulama izni GÖNDER'i kapsasa bile, o izin altında **hiç temas
   edilmemiş alıcıya** ilk gönderim kart gösterir. Kart onaylanırsa alıcı bu izin için "tanındı" işaretlenir;
   "Yalnız bu sefer" seçilirse işaret konmaz ve sonraki gönderim yine karttır. "Bu kişiye her zaman" zaten
   alıcıya bağlıdır; başka alıcıda eşleşmez.
6. **Hız sınırı:** Aynı alıcıya her izin türünde **3 gönderim / 3 dakika**. Sınır aşılınca kart gösterilir;
   kart onaylanınca sayaç sıfırlanır.

İlk kart her kapsamda her zaman gösterilir: izin, ancak kullanıcı o kartı gördükten sonra doğar.
Aynı kapsamdaki tekrarlar cevaplanır. Gönderim içeriği değişince yeniden sorulmaz (§6).

### 5. Modlarla ilişki ve kesin öncelik

Modlar varsayılanı tarif eder. Açık kullanıcı izinleri ("1 saat", "her zaman") sessiz pencere gibi
kullanıcının kendi seçimidir ve varsayılan kartı susturabilir; ama zorunlu kartların hiçbirini geçemez.
"Bu görev boyunca" varsayılan kapsamdır, açık bir tercih değildir; otonomda dışa giden kartı susturmaz.

**Kesin sıra (hiçbir izin yukarıdakini geçemez):**

1. Hardline / DANGEROUS → ret.
2. `UserOnly` (şifre alanı vb.) → kart + parmak izi.
3. Kayıtlı "Her zaman sor" (`AlwaysAsk`), konektörün bildirim metni taşıyan adımı, güvenilmeyen argümanlı
   çağrı → kart.
4. `AppAccess.OFF` → ret.
5. Para / kilit / sistem türü → kart (+ gerekiyorsa parmak izi).
6. Görev allow-list'i (`TaskCalls.Grant`) → kendi kararı (izin onu genişletmez, kısmaz).
7. Tam onay → kart yok (izin okunmaz).
8. **Açık kullanıcı izinleri:** "Bu kişiye her zaman" > "Bu uygulama için 1 saat" → dışa giden kartı
   **her modda** susturur (sessiz pencere gibi).
9. Otonom mod → dışa giden kart, diğer güvenli araçlar otomatik.
10. "Bu görev boyunca" izni → kartı cevaplar; otonomda dışa giden kartı **susturmaz**.
11. Sessiz pencere (10 dk) → kartı cevaplar.
12. Aksi → kart.

- **Sor:** varsayılan kart. Açık izin yalnız kullanıcının önceki cevabıyla tekrarları kapatır; yeni kapsam
  yine karttır.
- **Otonom:** güvenli araçlar zaten otomatik. Aynı alıcıya tekrar gönderim "Bu görev boyunca" kapsamında
  olsa bile **kart gösterir**. Buna karşılık kullanıcının açıkça yarattığı "1 saat" veya "her zaman" izni
  dışa giden kartı her modda susturur; bu, sessiz pencereyle aynı statüdedir.
- **Tam onay:** hiç kart yok; izin gereksizdir ve okunmaz. Tam onay kapatılınca mevcut izinler silinmez;
  çipte ve listede görünür.
- **"Her zaman sor" (uygulama başına):** Tam onayda bile kart çıkarır; her izni ezer.
- **Sessiz pencere (10 dk):** İzin daha dar ve daha uzundur; ikisi de varsa izin önce raporlanır. Sessiz
  pencere yalnız varsayılandan gelen kartları atlar; izin de aynı sınırda çalışır.
- **Görev allow-list'i (`TaskCalls.Grant`):** Ayrı katman. Görev içindeyken allow-list karar verir; ölçekli
  izin onu ne genişletir ne kısar. Görev izni yoksa izin devreye girebilir.

### 6. Dışarı giden işlemlerde sınır

| İşlem | Bu görev boyunca | 1 saat uygulama | Bu kişiye her zaman | Not |
|---|---|---|---|---|
| Aynı alıcıya tekrar gönderim (aynı uygulama) | ✓ | ✓ | ✓ | İlk gönderim her zaman kart; 3/3 dk |
| Yeni alıcı (ilk temas) | ✗ | ✗ | ✗ | Her zaman kart |
| Farklı uygulama / farklı araç | ✗ | ✗ | ✗ | Yeni kapsam |
| Banka/finans uygulamasında işlem | ✗ | ✗ | ✗ | Hardline |
| Para, kilit, sistem kabuğu | ✗ | ✗ | ✗ | Parmak izi / kart |
| Finans dışı ekrana dokunma | ✓ | ✓ | — | "Her zaman" alıcıya bağlıdır; `BoundApproval` yine hedefi doğrular |
| Okuma | zaten sormaz | — | — | — |

- **Hız sınırı her izin türünde geçerlidir:** aynı alıcıya 3 dakikada en çok 3 gönderim. Aşılınca kart
  çıkar; kart onaylanınca sayaç sıfırlanır.
- Gönderim izni içeriği **görmez**: aynı alıcıya farklı içerik gönderilebilir; içerik değişince yeniden
  sorulmaz. Telafi: içerik her seferinde sohbette görünür, hız sınırı vardır ve audit'te kapsam yazılır.
- "1 saat" uygulama izni GÖNDER'i kapsasa bile ADR-0051'in uygulama matrisi gevşemez: matris GÖNDER için
  hâlâ kalıcı "izinli" sunmaz, `AppAccess.OFF` her izni reddeder. Buradaki izin karttan verilen süreli bir
  cevaptır, kayıtlı matris kuralı değildir.
- `password_fill`, kasa, PIN ve finans eylemleri hiçbir izne konu olmaz.

### 7. SENSITIVE / DANGEROUS sınırları

- **DANGEROUS:** hiç çalışmaz; izin yok, istisna yok.
- **SENSITIVE:** varsayılan kart. İzin yalnız türü MESSAGE, SCREEN veya GÖNDER ise ve §4'teki zorunlu kart
  listesinde değilse geçerli. Para/kilit/sistem SENSITIVE her zaman kart + gerekiyorsa parmak izidir.
- **Hardline:** her şeyden önce çalışır; izin listesine hiç bakılmaz. Hardline yalnız sıkılaşır (kural 2).
- **AppAccess OFF:** ret. İzin, kullanıcının kapattığı bir eylemi açamaz (ADR-0051 "yalnız kısıtlar").

### 8. Görünürlük, iptal ve denetim

- **Ayarlar → Onay** sayfasında (P0-18 ile aynı sayfa) **Aktif izinler** listesi: her satırda
  `araç · uygulama · hedef · tür · kalan süre ("süresiz" olabilir) · kaynak kart`. Satırda [Geri al],
  üstte [Tümünü geri al].
- Sohbet yazma alanında etkin izin çipi: `WhatsApp · 42 dk · geri al` veya `WhatsApp · Ayşe · süresiz · geri al`.
  Tek dokunuş iptal.
- İptal anında çalışan çağrı: kart cevabından sonra canlılık kontrolü yapılır; iptal edilen izinle hiçbir
  yeni çağrı çalışmaz.
- **Audit** (cihazda, `AuditLog`): `grant id=… scope=tool/pkg/target span=HOUR|ALWAYS|TASK
  action=CREATE|USE|REVOKE|EXPIRE`. Alıcı ham adres yerine **maskeli** yazılır (`+90 5** *** 42`);
  mesaj içeriği yazılmaz.
- P0-18 kartındaki **Neden?** satırı hangi iznin cevapladığını söyler: `izin: WhatsApp · 1 saat`,
  `izin: WhatsApp · Ayşe · süresiz` veya `izin: hedef yok, yalnız görev`.

### 9. `PolicyEngine` arayüzü değişmeden yapılabilir mi?

**Evet, önerilen yol bu.** `PolicyEngine.check(tool, args)` ve `Approvals.ask(tool, title, detail)` imzaları
aynı kalır:

- `PolicyEngine`, kapsam anahtarını argümanlardan hesaplayıp çağrı bağlamına yeni bir coroutine öğesi
  koyar (bugünkü `TaskCalls.AlwaysAsk` / `Outward` deseni): `TaskCalls.ApprovalScope(tool, pkg, target, kind)`.
- `ApprovalCenter` bu öğeyi okur, `ApprovalGrants` deposuna bakar; kapsam yoksa bugünkü davranış.
- Ayarlar sayfası aynı depoyu doğrudan okur (AppAccess ekranı gibi).
- `PolicyEngine`'in kurucu parametreleri artmaz; `PhoneTool`, `ToolResult`, `Approvals` arayüzleri değişmez.

Alternatif: `Approvals.ask`'e isteğe bağlı `scope` parametresi eklemek. Bu arayüz değişikliğidir ve ADR
zorunlu kılar; bağlam öğesiyle aynı bilgi kanal dışından gelebildiği için tercih edilmedi.

### 10. Saldırı senaryoları

- **Prompt injection ile verilmiş izni kötüye kullanma:** Zararlı metin "şu kişiye gönder" veya "şu aracı çağır"
  diyebilir. İzin model tarafından yaratılamaz; yalnız kullanıcı kartından doğar. Yine de:
  - argümanı güvenilmeyen metinden türeyen çağrı `AlwaysAsk` olur (izin cevaplayamaz);
  - "1 saat" izni olsa bile yeni alıcıya ilk gönderim karttır; "her zaman" izni tek alıcıya bağlıdır;
  - aynı alıcıya gönderim 3/3 dk ile sınırlıdır, aşılınca kart çıkar;
  - gönderim içeriği sohbette görünür ve audit'te kapsam yazılır;
  - konektörün bildirim metni taşıyan adımı her zaman sorar.
- **Kapsam genişletme:** Model farklı alıcı/uygulama/araç denerse `scopeKey` eşleşmez → kart. Paket
  argümandan değil ön plandan gelir; hedef yalnız doğrulanmış yapılandırılmış alandan ve numara parmak
  izinden. Araç adı normalizasyonu takma adı kapatır. Kişi defterindeki numara değişirse parmak izi
  değişir → kart.
- **İzin sahteleme / tekrar:** İzinler uygulama özel dizininde (`SharedPreferences`, model yazamaz);
  kimlikler sabittir, nonce değildir. Ekran eyleminde `BoundApproval` yine hedefi yeniden doğrular; ekran
  değiştiyse izin hiçbir şey yapmaz.
- **Yarış (TOCTOU):** Süre bitişi ve iptal, çalıştırmadan hemen önce yeniden okunur; saat geri alınırsa
  geçen süre `SystemClock.elapsedRealtime` benzeri monoton sayaçla sınırlanır.
- **Süresiz izin:** "Bu kişiye her zaman" kullanıcının bilinçli tercihidir; riski listede görünürlük, tek
  dokunuş iptal, alıcı parmak izi, hız sınırı ve audit ile sınırlanır, sıfırlanmaz.
- **Tam onay beklentisi:** Kullanıcı Tam onayı kapatınca mevcut izinler sürer (kullanıcı kararı); çip ve
  liste bunu görünür kılar.

## Sonuçlar

- Artı: Aynı iş için tekrar tekrar sorulmaz; kapsam dar, süreli veya açıkça süresiz ve görünür. Her izin
  iptal edilebilir ve audit'te izlenir. Hardline, AlwaysAsk, UserOnly ve konektör kapısı aynen korunur;
  hiçbir izin onların üstüne çıkamaz.
- Eksi: Onay durumu çoğalır (görev, uygulama, alıcı, süre); "her zaman" süresiz bir izindir ve yanlış
  alıcıya verilirse kalıcı risk taşır. "1 saat" izni GÖNDER'i kapsadığı için ADR-0051'in varsayılanından
  daha geniştir; yeni alıcı kartı, hız sınırı ve maskeli audit bunu sınırlar ama sıfırlamaz.
- Testler (uygulama sırasında, önce kırmızı): karar merdiveni tablosu; süre bitişi; kapsam uyuşmazlığı;
  AlwaysAsk > izin; hardline hiç etkilenmez; yeni alıcı ilk temasta kart (1 saat izni varken); 3/3 dk sınırı;
  açık izin otonomda dışa giden kartı susturur, "görev boyunca" susturmaz; kart açıkken iptal; audit
  maskeleme; Tam onay aç/kapa ve yeniden başlatma sonrası izin sürer; içerik değişince yeniden sorulmaz.
- Yeni bağımlılık yok; Room şeması değişmez (prefs JSON).

## Alternatifler

- **Yalnız sessiz pencereyi uzatmak (10 dk → 1 saat, tür bazlı):** En basit, ama uygulama/görev/alıcı kapsamı
  yok; kullanıcı "neye izin verdim" göremez. Reddedildi.
- **Her uygulama için AppAccess matrisini genişletmek:** Zaten var (ADR-0051) ve yalnız üç eylem sınıfı +
  süre tutuyor; görev ve alıcı kapsamı yok. Yetersiz.
- **Görev allow-list'ini sohbete taşımak:** Görev izni kullanıcıya sormadan karar verir; sohbet için bu
  güvenlik sözleşmesini tersine çevirir. Reddedildi.
- **`Approvals.ask` imzasını genişletmek:** Arayüz değişikliği; bağlam öğesi aynı bilgiyi kanal dışından
  taşıyor. Reddedildi, arayüz gerçekten yetmezse ayrı ADR.

---

## Kullanıcı kararları (2026-12-12)

1. **"Bu kişiye her zaman" v1'de var:** kapsam = uygulama + doğrulanmış alıcı parmak izi (yalnız
   yapılandırılmış/doğrulanabilir alanlardan; ekran veya bildirim metninden asla). Süresiz; Ayarlar → Onay
   listesinde; tek dokunuşla iptal. Alıcı kimliği doğrulanamıyorsa seçenek gizlenir.
2. **"Bu uygulama için 1 saat" GÖNDER'i de kapsar** (kullanıcı seçimi). Yine hariç: para/kilit/sistem,
   DANGEROUS, Hardline. Bu izin altında hiç temas edilmemiş alıcıya ilk gönderim bir kez kart gösterir
   (prompt injection'ı yeni numaraya karşı korur).
3. **Kart arayüzü:** tek [Onayla] + kapsam çipi; varsayılan "Yalnız bu sefer".
4. **Otonom mod:** "Bu görev boyunca" varsayılan kapsamında aynı alıcıya tekrar gönderim yine kart gösterir.
   Ama kullanıcının açıkça yarattığı izin ("1 saat" veya "her zaman") sessiz pencere gibi kullanıcının kendi
   seçimidir ve dışa giden kartı **her modda** susturur.
5. **"Bu görev boyunca" sert tavanı 30 dk.**
6. **İzinler Tam onay aç/kapasından ve yeniden başlatmadan etkilenmez;** süresi dolana veya iptal edilene kadar
   sürer. ("Bu görev boyunca" görev/tur bitince ölür.)
7. **Audit'te alıcı maskelenir** (`+90 5** *** 42`).
8. **Aynı alıcıya 3 gönderim / 3 dakika sınırı her izin türünde geçerli;** aşılınca kart çıkar.
9. **İçerik değişince yeniden sorulmaz.**
10. **Değişmeyenler:** Hardline/DANGEROUS hiçbir zaman izne konu değil; uygulama başına "Her zaman sor"
    (`AlwaysAsk`) her izni ezer; bildirim metni taşıyan konektör adımı her zaman sorar; `AppAccess.OFF`
    izinle açılmaz; `PolicyEngine` ve `Approvals.ask` imzaları değişmez.

---

## Değişiklik (2026-12-13): Tam onayda yalnız para kart ister

Cihaz bulgusu: Tam onay açıkken bile kartlar geri geliyordu. Üç neden bulundu ve kapatıldı:
`AlwaysAsk` (kayıtlı uygulama "her zaman sor"u dahil) Tam onaydan **önce** karar veriyordu; bir görev
penceresi açıkken Tam onay phone-mcp çağrılarında askıya alınıyordu (sızan bir pencere bunu kalıcı yapıyordu);
ve görev-penceresi bloğu, ara basamağa hiç uğramadan kart gösteriyordu — "1 saat" izni o basamakta
sorgulanamıyordu bile.

Kullanıcı kararı (2026-12-13): **"Tam onayda ödeme hariç hiçbir şey onay istemesin."**

- Tam onay her taşıma yolunda (sohbet, phone-mcp, görev penceresi açıkken) her kartı susturur: kayıtlı
  uygulama `ASK`'i, `ASK_OUTWARD`, `CARD_REQUIRED` araçları (ekran dokun/yaz, `android_shell` girdi dahil),
  gönderimler ve `api_service_*` dahil. §5'teki 3. basamak ("her zaman sor Tam onayda bile kart çıkarır")
  bu değişiklikle **Tam onay için geçersizdir**; Sor ve Otonom'da aynen geçerlidir.
- Tam onayda kart gösteren tek sınıf **para hareketi**dir: `MoneyActions` (`policy/MoneyActions.kt`) —
  vadeli emir araçlarının tamamı (`futures_propose`, `futures_stop_propose`, `futures_action_propose` ve
  emir ekleme/değiştirme/iptal/kapama adları) ve ayrılmış genel ödeme/transfer adları. Bilinmeyen araç para
  değildir; kağıt (sanal) vadeli araçları ile yerel defter araçları (bütçe/pertföy/depozito) para sayılmaz,
  gerçek para taşımazlar.
- Değişmeyenler: Hardline/DANGEROUS retleri, finansal uygulamada ekran kontrolü bloğu
  (`Hardline.isFinancialApp` → `NeedsUser`), `AppAccess.OFF` ve kapalı araç gruplarının retleri,
  görev allow-list'i kararları (izinliyse kart yok, listede değilse ret — kart değil) ve ADR-0042'nin
  yalnız-kullanıcı şifre alanı kartı (`UserOnly`; para değil kilit kartıdır, Tam onay onu da cevaplayamaz).
- Konektörün güvenilmeyen bildirim metni taşıyan adımı Tam onayda kart göstermez; bilinmeyen/DANGEROUS
  adım yine reddedilir, retler ve finans bloğu yine çalışır, Sor/Otonom'daki kart davranışı değişmez.
- `PolicyEngine` ve `Approvals.ask` imzaları yine değişmez; karar `GrantLadder` basamaklarındadır
  (yeni `money` / `userOnly` girdileri).
