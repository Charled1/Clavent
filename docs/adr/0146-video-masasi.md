# ADR-0146: PC'de video masası

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 9, adım 14. [ADR-0145](0145-ekipler.md) üstüne kurulur.

## Karar
1. Video bir ekiptir: Metin, Görsel, Ses, Müzik, Birleştirme. İlk ikisini ajanlar, son üçünü Clavent'in kendisi yapar. Ajanın planından harcanmaz.
2. Metin parçası sahneleri tek bir JSON bloğunda verir: süre, ekranda ne var, ne söyleniyor, müziğin havası. Kullanıcı bunu liste olarak görür. Blok okunamazsa parça "olmadı" sayılır, sonrakiler yanlış şey üretmez.
3. Her parça sahnelerin yalnız kullandığı kısmına bakar. Cümle değişince görsel, görsel değişince ses yeniden yapılmaz. Görselde yalnız değişen sahne istenir; ajan ötekilere dokunsa bile
   eski dosyalar geri konur. Birleştirmede de yalnız değişen sahnenin parçası yeniden yapılır.
4. Ses için iki yol vardır: Windows'un kendi sesi (ücretsiz, anahtarsız, bilgisayarda) ve Google'ın ses modeli. Müzik Google Lyria'dır.
5. Google'dan para harcayabilecek her parça önce tek kartla sorar. Tutar koda yazılmaz: o an Google'ın fiyat sayfasından okunur, en yüksek olanı gösterilir. Sayfa okunamazsa kart bunu söyler.
   "Hayır" ya da süresi dolan kart parçayı durdurur, film müziksiz ya da sessiz biter ve bunu söyler.
6. Google anahtarı panodan alınır, bir kez Google'a sorulup DPAPI ile kilitlenir, `curl`e girişinden gider. Hata metni gösterilmez, yalnız numarası yorumlanır.
7. Birleştirme kurulu FFmpeg iledir, yoksa kullanıcı düğmeyle `winget`ten kurar. Clavent FFmpeg dağıtmaz. HyperFrames kullanılmadı: Node ister ve FFmpeg yetti.
8. FFmpeg SVG açamaz. SVG görseli Edge'in penceresiz kipi, bir sayfanın içindeki resim olarak çizer; böyle betik çalışmaz, dışarıdan bir şey yüklenmez.
9. Codex'in ürettiği resim kendi klasöründe kalır. Clavent yerini Codex'in bildirdiği olaydan alır, resim olduğuna ilk baytlarından bakar ve sahnenin numarasıyla parçanın klasörüne kopyalar.

## Ölçüm
2 Ocak 2027, gerçek Claude Haiku ve Codex, Windows'un Türkçe sesi, FFmpeg 9.0.2. İstek: 30 saniyelik, beş sahneli Türkçe video.

| Parça | Süre | Sonuç |
|---|---|---|
| Metin | 16 sn | Beş sahne, her biri 6 sn |
| Ses | 1 sn'den az | Beş cümle |
| Görsel | 253 sn | Beş PNG, aynı çizgide |
| Birleştirme | 16 sn | 30,02 sn, 1920x1080, sesli, müziksiz |

Sonra pencerede üçüncü sahnenin cümlesi değiştirildi: beş görselin, öteki dört sesin ve dört klibin baytları aynı kaldı; yalnız üçüncü ses, üçüncü klip ve film yenilendi.
İlk iki gerçek koşu film vermedi: Codex SVG çizdi, sonra da yaptığı resimlerin yeri yanlış olaydan okundu. 8. ve 9. karar bunlardan çıktı.
Yalnız görseli yenileme ("Başka görsel yaptır") gerçek Codex'le denenmedi, sahte programla denendi.

## Denenmedi
Google'ın sesi ve müziği yalnız sahte sunucuyla denendi; gerçek anahtarla denenmedi. macOS ve Linux'ta Windows sesi ve Edge yoktur, orada ses Google'dan, görsel PNG olmalıdır.
