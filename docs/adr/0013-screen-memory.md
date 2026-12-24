# ADR-0013: Ekran hafızası (Obsidian kasasında)

**Durum:** Kabul · **Tarih:** 2026-11-12

## Karar
- Kullanıcı açarsa (varsayılan **kapalı**) uygulama, kullanıcının kendi ekranında gördüğü metni Obsidian kasasındaki
  bir klasöre günlük Markdown notları olarak yazar: `<kasa>/Ekran Hafızası/YYYY-AA-GG.md`, ekran başına
  `## SS:DD · Uygulama · Başlık` bölümü. Ayrı bir veritabanı ya da dizin yoktur; tek doğruluk kaynağı notlardır.
  Böylece Obsidian ve başka araçlar aynı veriyi okur. Yeni bağımlılık yok.
- Yakalama: `PhoneAccessibilityService` her olayda yalnızca bir zamanlayıcı kurar; ekran 1,5 sn sakinleşince
  `ScreenMemory` metni tek bir arka plan iş parçacığında okur. Aynı uygulamada yalnızca yeni satırlar yazılır;
  40 karakterden az yenilik atlanır. Her zaman kullanıcının ekranı okunur, arka plan (sanal) ekranı değil.
- Araçlar (`memory` grubu, ikisi de READ): `memory_search`, `memory_timeline`. Sonuçlar `<untrusted>` sarmalındadır.

## Asla kaydedilmeyenler
- `Hardline.isFinancialApp` ile eşleşen uygulamalar. Ayarlar'daki finans muafiyeti burada **geçerli değildir**.
- Parola alanı içeren ekranların tamamı, kilit ekranı, sistem arayüzü, başlatıcı, uygulamanın kendisi, Obsidian.

## Güvenlik notları
- Notlar paylaşılan depodadır: depolama izni olan uygulamalar ve kasayı eşitleyen her şey okuyabilir. Kullanıcı bunu
  açarken onay metninde görür. Bu, verinin başka araçlarca okunabilmesi isteğinin bedelidir.
- Silme ve saklama süresi temizliği yalnızca klasörün içindeki, adı `YYYY-AA-GG.md` kalıbına uyan dosyalara dokunur.
- Ekran metni not biçimini bozamaz: `#` ve `---` ile başlayan satırlar kaçırılır.
- Loglara içerik yazılmaz; yalnızca "yakalama başarısız" bilgisi.
- Ajan bu özelliği açamaz, klasörü değiştiremez, not silemez: bunlar yalnızca Ayarlar'dadır.

## Günlük özet
- Ayrı anahtar, varsayılan **kapalı**: açıkken biten günün ham notu tek bir Claude çağrısıyla (Haiku) kısa bir günlüğe
  çevrilir ve `Özetler/YYYY-AA-GG özet.md` olarak yazılır. Bu, o günün ekran metninin (en fazla ~24 bin karakter)
  modele gönderilmesi demektir; anahtarın açıklamasında yazar. Metin `<untrusted>` sarmalında gider.
- "Tümünü sil" ve saklama süresi özetlere dokunmaz (adları günlük not kalıbına uymaz); özetler kullanıcının notudur.

## Bilinen sınırlar
- Yalnızca metin; resim, video ve metnini erişilebilirlik ağacına koymayan arayüzler kaydedilmez.
- Arama dizinsizdir (notlar taranır) ve kelime tabanlıdır.
- Kalıcı bildirimde durum göstergesi yok; durum Ayarlar'da görünür. Kullanıcı Ayarlar'dan ek uygulamaları hariç tutabilir.

## Ek (2026-11-14): Bildirim geçmişi

Bildirimler de kasaya yazılır: ekran hafızası klasörünün yanındaki `Bildirimler/YYYY-MM-DD.md`, bildirim başına bir satır
(`- HH:mm · uygulama · başlık — metin <!-- pkg:paket -->`, 300 karakter). Amaç: öneri kartlarının yeniden başlatmadan
sonra durması; uygulama açılışta son 24 saati okur (otomasyon tetikleyicileri yeniden çalışmaz).

- Yalnızca ekran hafızası açıkken yazılır, aynı saklama süresiyle budanır.
- `Hardline.isFinancialApp` eşleşen uygulamalar hiçbir istisnayla yazılmaz; `memoryExcluded` ve kendi bildirimlerimiz de.
- Finans uygulamasının fatura bildirimi için kasaya değil uygulamanın özel tercihlerine yalnızca (paket, zaman) yazılır;
  kart yeniden başlatmadan sonra yalnızca uygulama adını gösterir.
- Paylaşılan depolamadaki bu dosyaları depolama izni olan diğer uygulamalar okuyabilir (ekran hafızasındaki uyarı geçerli).
