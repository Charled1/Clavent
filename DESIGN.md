# Clavent tasarım kuralları

Yeni bir ekran çizmeden önce okunur, ekran bitince ona göre denetlenir. Değerlerin asıl yeri koddur
(`app/src/main/java/dev/clavent/ui/theme/`); burada ne işe yaradıkları yazar. Hangi parçanın ne zaman
kullanılacağı [docs/design/components.md](docs/design/components.md), stiller [ADR-0121](docs/adr/0121-stiller.md) içindedir.

## 1. Hava
Sakin bir zemin, üstünde az sayıda net kart, tek vurgu rengi. Ekran önce sonucu söyler, ayrıntı dokununca açılır.
Canlılık süsten değil ajanın gerçekten yaptığı işten gelir: hareket eden bir şey varsa bir iş sürüyordur.

## 2. Renkler
Ekran kodu renk değeri yazmaz, görevin adını kullanır (`Cp.colors`). Değerler stile ve açık/koyu temaya göre değişir.

| Ad | Görevi | Clavent açık | Clavent koyu |
|---|---|---|---|
| `bgBase` | sayfa zemini | `#F1EEE6` | `#1B2138` |
| `bgLayer1` | kart | `#FBFAF5` | `#262D4A` |
| `bgModule` | kart içindeki küçük alan | `#E7E3D8` | `#313A5E` |
| `labelPrimary` | başlık ve ana yazı | `#171C33` | `#E4E0D5` |
| `labelSecondary` | açıklama | `#434A63` | `#C5CADC` |
| `labelTertiary`, `labelCaption` | küçük bilgi, saat, dipnot | `#525972` | `#AFB6CE` |
| `accent` / `onAccent` | dokunulacak şey / üstündeki yazı | `#2C3765` / `#F4F0E4` | `#E6CF86` / `#11152A` |
| `accentSoft` / `accentText` | seçili zemin / vurgulu yazı | `#E3E4EE` / `#2C3765` | `#3A3B4C` / `#E6CF86` |
| `success`, `warn`, `error`, `info` | yalnızca durum | `#1F5F4C`, `#6F4700`, `#9E2A20`, `#1F4F7A` | `#8CCBB8`, `#E8BC6E`, `#F5A79D`, `#A3C4DF` |

- Durum renkleri süs veya grafik serisi olarak kullanılmaz ve yanında yazı ya da simge bulunur.
- Her yazı zemininde en az 4,5:1 karşıtlık verir (`ContrastTest`).
- Rastgele bir dolgu üstündeki yazı için `readableOn(fill)`.

## 3. Yazı
Başlıkta Unbounded, okunan yazıda Onest, tek ölçek (`MaterialTheme.typography`). Ekran kodu elle `sp` yazmaz.

| Kademe | Boy | Görevi |
|---|---|---|
| `display*` | 40 / 36 / 32 kalın | tek büyük sayı veya karşılama başlığı; ekranda en fazla bir tane |
| `headline*` | 28 / 24 / 20 | sayfa ve bölüm başlığı |
| `title*` | 18 / 16 / 14 | kart ve satır başlığı |
| `body*` | 16 / 14 / 13 | okunan yazı; sohbet 16 |
| `label*` | 14 / 12 / 11 | düğme, çip, küçük bilgi |

Büyük harfli etiket yoktur. Bir kartta en fazla üç ayrı boy bulunur.

## 4. Boşluk
Tek ölçek vardır: `Space` 2, 4, 8, 12, 16, 24, 32. İkinci bir ölçek karıştırılmaz.

- Sayfa kenarı 16, kart içi 16, aynı konunun satırları arası 8 veya 12, ayrı konular arası 24.
- Dokunulan her şey en az 48.
- 3, 5 ve 7 gibi değerler yalnızca bir çizimin içinde (nokta, grafik çubuğu) veya simgeyi yazıya hizalarken olur.

## 5. Köşe ve derinlik
- Köşe `Radius`'tan gelir: küçük alan `sm`, alan ve düğme `md`, kart `lg`, alttan açılan pencere `sheet`.
- Derinlik zemin farkıyla verilir. Gölge süs için kullanılmaz.
- Kartın içine kart konmaz; ayırmak için boşluk, yetmezse ince çizgi.
- Cam stilinde zemin `Modifier.page()`, kart `panelFill()` ve `panelLine()` ile çizilir. Açılan pencere ve menü dolu renktir.

## 6. Hareket
- Yer ve boy değişimi `Motion.move()`, parmağın altındaki `Motion.snap()`, görünüp kaybolma `Motion.fade()`.
- Sürekli hareket yalnızca süren bir iş için vardır ve iş bitince durur.
- Ajanın hali tek bir çizimle anlatılır: `WorkCloud`. Yeni bir bekleme işareti eklenmez.
- Hareketli çizim yalnızca çizim aşamasında değer okur, ekranı yeniden kurmaz.
- Her kare bütün pencereyi yeniden çizer. Yavaş hareket saniyede 15 kareyi geçmez, yalnızca bir değişim anında hızlanır; yeni hareket cihazda işlemci payıyla ölçülür.
- Telefonda animasyonlar kapalıysa hareketin son hali durağan gösterilir.

## 7. Sözler
- Kullanıcıya "sen" denir, düğme ne olacağını söyler: "Kaydet", "Gönder".
- Ajanın adımı iş olarak anlatılır, araç veya komut adıyla değil.
- Boş ekran neden boş olduğunu ve ilk adımı söyler. Hata ne olduğunu ve nasıl düzeleceğini söyler.
- Bütün metinler `strings.xml` içindedir, Türkçe ve İngilizce.

## 8. Geniş ekran
Yazı ve satır sayfaları en fazla 640 genişler ve ortada durur (`Modifier.readable()`). Haritalar ve grafikler genişliği kullanır.
Yazı boyu en büyükken hiçbir satır kesilmez, sarılır.

## 9. Yap / yapma

| Yap | Yapma |
|---|---|
| Kartta bir ana düğme | yan yana iki dolu düğme |
| Ayar sayfasında bir cümle ve en fazla dört satır | her seçeneği tek sayfaya dökmek |
| Aynı satır üst üste gelince tek satırda topla | aynı cümleyi alt alta yazmak |
| Sayının yanında neye göre olduğunu söyle | açıklamasız yüzde veya puan |
| Beş stilde ve iki temada bak | yalnızca kendi stilinde bakmak |

## 10. Yeni ekran nasıl yapılır
1. Ekranın tek işini bir cümleyle yaz.
2. En az iki ayrı düzen çiz, birini seç, nedenini yaz.
3. Var olan parçalarla kur; parça yetmezse `ui/theme` içine ekle.
4. Açık, koyu ve büyük yazıyla test görüntüsü al, görüntülere bak.
5. Bu dosyaya karşı denetle: boşluk, yazı boyu sayısı, vurgu sayısı, söz, 48 dokunma alanı.

Başka markaların adı, yazı tipi, simgesi ve renk takımı kullanılmaz; onlardan yalnızca yöntem öğrenilir.
