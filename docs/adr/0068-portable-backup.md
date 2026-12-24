# ADR-0068: Taşınabilir yedek bölümü (sağlık + isteğe bağlı sırlar)

Tarih: 2026-12-13 — Durum: **kabul** (ADR-0062'nin üstüne eklenir; isimlendirme geçişi `dev.clavent` hazırlığı)

## Bağlam
`applicationId` değişimi yeni bir kurulum demektir: yeni UID, yeni Android Keystore anahtarları.
Mevcut yedek (ADR-0062) paket bağımsızdır ve aktarılır; ancak iki sınıf veri bağlı kaldıkları
anahtarla birlikte ölür:

1. **`health.db` alanları:** `measurement`, `med`, `entry`, `lab_result`, `lab_draft` satırlarının
   `payload` sütunu `KeystoreFieldCipher` (`claudephone_health`) ile şifrelidir. Geri yüklenen
   satırlar yeni kurulumda çözülemez; uygulama onları atlar, yani sağlık geçmişi sessizce kaybolur.
2. **`SecretStore` girdileri:** API anahtarları, Binance anahtar çifti, cihaz PIN'i, uygulama
   parolaları ve MCP tokenları `secrets` prefs'inde Keystore anahtarıyla (`claudephone_secrets`)
   şifrelidir. ADR-0062 bunları bilinçli olarak yedek dışı tutar.

Self-ADB anahtarı (`files/self-adb`, ADR-0063) bu işin dışındadır: taşınmaz, eşleştirme yeni
kurulumda yeniden yapılır.

## Karar
1. **Biçim sürümü 2.** Manifest `format` alanı 2 olur; okuyucu 1 ve 2'yi kabul eder. Kap sihiri de
   sürümlenir: yeni yazımlar `ORIONBK2`, okuyucu `ORIONBK1` ve `ORIONBK2` kabul eder. Başlık düzeni
   (sihir + tur + tuz + IV) aynıdır. Format 1 yedekleri (taşınabilir bölüm yok) aynen geri yüklenir.
2. **Taşınabilir bölüm:** zip'e `portable.json` girdisi eklenir; manifestte `portable` satırı
   (girdi adı, sır bayrağı, sağlık satırı sayısı, sır sayısı) tutulur ve girdiler kümesi denetimine
   girer. Bölüm, diğer her girdi gibi aynı PBKDF2 + AES-256-GCM kabının içindedir.
3. **Sağlık (varsayılan dahil):** Dışa aktarmada, zip'e giren `health.db` kopyasındaki her satırın
   payload'ı kurulu Keystore anahtarıyla **çözülür** ve düz JSON olarak bölüme yazılır (tablo + satır
   kimliğiyle). Çözülemeyen satır atlanır — uygulamanın kendisi de onları atlar. Geri yüklemede,
   değişimden (swap) **önce**, taşınan her satır yeni kurulumun `KeystoreFieldCipher`'ıyla yeniden
   şifrelenip aynı tablo/kimlik satırına yazılır; satır bulunamazsa veya tablo bilinmiyorsa geri
   yükleme atomik değişimden önce reddedilir, hiçbir şey yazılmaz.
4. **Sırlar (yalnız opt-in):** "Sırları da dahil et" onay kutusu varsayılan **kapalıdır**. Açılırsa
   uyarı metni görünür; `SecretStore` girdileri düz değer olarak bölüme girer ve geri yüklemede,
   dosya değişimi başarılı olduktan sonra yeni Keystore anahtarıyla `SecretStore`'a yeniden yazılır.
   Sırlar hiçbir loga, araç sonucuna ya da bu kaptan başka dışa aktarımı girmez. Self-ADB anahtarı
   taşınmaz; yeni kurulumda eşleştirme yenilenir (kullanıcı arayüzünde de söylenir).
5. **Tehdit modeli:** Bölüm düz metin taşır; tek koruma yedek parolasıdır (PBKDF2 ile 600k tur).
   Parola zayıfsa ya da dosya ele geçirilirse sağlık verisi ve (opt-in yapıldıysa) tüm sırlar ele
   geçer. Bu yüzden sırlar varsayılan dışıdır, uyarı açıktır ve parola politikası (≥8 karakter)
   değişmez; güçlü parola önerisi arayüzdedir. Kurcalanmış bölüm GCM etiketiyle ve manifest
   sayılarıyla yakalanır; hiçbir değer loglanmaz. Açık kalan yüzeyler `docs/threat-model.md`'ye
   işlenir.

## Sonuçlar
- Artı: yeni kuruluma geçişte sağlık geçmişi ve (kullanıcı seçerse) sırlar kaybolmaz; eski
  yedekler aynen açılır; yeni bağımlılık yok.
- Eksi: taşınabilir bölüm düz metin taşıdığı için kaptaki en hassas içerik odur; opt-in sırlar
  parolanın bütün gücüne emanettir. ADR-0062'nin "sırlar asla dışa aktarılmaz" vaadi bu ADR ile
  "varsayılan olarak asla; kullanıcı açıkça isterse yalnız bu şifreli kapta" olarak daralır.
- Testler: sahte Keystore anahtarlarıyla (A → B) sağlık ve sır round-trip'i, varsayılan dışlama,
  format-1 geri yükleme, yanlış parola temiz reddi, bölümü bozuk yedeğin reddi, DiagLog'da sır yok.

## Ek: kapsam tam olsun (2026-12-23)
Paket adı değişmeden önce yapılan sayımda görevler, şablonlar, konektörler, mini uygulamalar, site tarifleri, eklenen sunucular, dersler,
eksik defteri, ajanın kendi aletleri, Proaktif belleği, yazılan özetler, sohbet başlıkları, beceri taslakları ve içe aktarılan seslerin
yedeğe girmediği görüldü. Hepsi eklendi.

- **Kapsam elle tutulmaz.** `BackupCatalog.LEFT_OUT` dışarıda kalanları gerekçesiyle sayar. `BackupCoverageTest` kaynak koddaki her
  `filesDir` yolunu iki listeden birinde arar; yeni bir kayıt yeri unutulursa test kırmızıya döner.
- **Bu telefonun anahtarıyla mühürlü dosya taşınmaz.** Hedefler gibi Proaktif belleği de yedeğe okunur kopyayla girer
  (`proactive/mind.json`). Yeni kurulum ilk açılışta onu kendi anahtarıyla mühürler ve okunur kopyayı siler.
- **Motorun `android` klasörü bütün olarak alınmaz.** İçindeki `app-layer.patch.yml` telefon anahtarını taşır; dosyalar tek tek sayılır.
- **Taşıma işaretleri de girer.** Onlar olmadan yeni kurulum eski bütçe notlarını ve hafıza kasasını ikinci kez içeri alırdı.
- Eski yedekler aynen açılır; biçim sürümü değişmedi. Bu sürümün yedeğini eski bir sürüm, tanımadığı kökler yüzünden reddeder.
- **Sürüm denetimi uygulamanın bildirdiği sürüme bakar, diskteki dosyaya değil.** Yeni kurulumda Room'un sürümü daha WAL dosyasındadır,
  ana dosya 0 der; vadelinin sabiti de 1'de kalmıştı. Bu yüzden yeni kuruluma geri yükleme "yedek uygulamadan yeni" diye reddediliyordu.
  Öykünücüdeki cihaz testi (`BackupContentsInstrumentedTest`) yakaladı.

## Ek: büyük yedek (2026-12-23)
Telefonda alınan iki yedek 40 bayt kaldı ve uygulama çöktü. Biçim 1 ve 2 zip'in tamamını tek GCM iletisi olarak şifreler; Android'in
şifreleyicisi böyle bir iletiyi sonuna kadar bellekte tutar. Yedek 128 MB'ı geçince tampon 256 MB'a büyümek ister, uygulamanın sınırı da
256 MB'dır. Açarken de aynı şey olurdu.

- **Yeni yazımlar `CLAVENT3` başlığını taşır.** Başlık düzeni aynıdır, içerik 1 MB'lık parçalar halinde ayrı ayrı şifrelenir. Her parçanın
  nonce'u: IV'nin ilk 7 baytı + parça numarası (4) + son parça işareti (1). Her parça başlığı da imzalar. Kesilmiş, uzatılmış ya da
  parçaları yer değiştirmiş dosya yanlış parola gibi reddedilir ve geride düz metin kalmaz.
- `ORIONBK1` ve `ORIONBK2` okunmaya devam eder. Çok büyük eski bir yedek (100 MB ve üstü) açılırken bellek yetmeyebilir.
- Testler: `BackupCryptoTest` (parça sınırları, kesme, sıra), `LargeBackupInstrumentedTest` (Android'de 600 MB).
- Taşınacak veri eski adlı uygulamada olduğu için düzeltme `dev.claudephone` için de bir kez yayımlanır; taşımanın yedeği onunla alınır.
