# ADR-0138: PC penceresi Blood'un kendi arayüz paketiyle çizilir

Tarih: 2027-01-02 · Durum: kabul. [ADR-0137](0137-pc-blood.md)'nin pencere kısmı.

## Bağlam
Pencere için iki yol vardı: Blood'un `pkg/ui` paketi ya da kendi çizim katmanımız. `pkg/ui` Windows'ta Direct3D 12 ile çiziyor, klavye, kaydırma ve yazıyı
hazır getiriyor. Ama C kodunu Visual Studio olmadan derlemeye hazır değil, paket olarak indirildiğinde de Windows başlıklarını kabul etmiyor.

## Karar
1. `pc/app`, Blood'un `ui`, `ui.desktop`, `ui.tokens` ve `motion` paketlerini kullanır. Başka kitaplık yok. `ui.desktop` yalnız klasör seçme penceresi içindir.
2. Paketler depoya konmaz. `pc/blood.sh` onları Blood'un kaynağından, derleyiciyle aynı sürümün sabit commit'inden `pc/pkg/` altına indirir ve çalışma alanının
   üyesi yapar. Derleyicinin denetimi kapatılmaz.
3. Windows başlıkları yalnız MinGW'de olduğu için paketlerin C kodunu GCC, gerisini Clang derler. Aradaki küçük sürücü `pc/windows/cc`, o da Blood'dur.
4. Ekranda ne olacağını **saf bir masa** (`Desk`) bilir: tıklama ve haber girer, yapılacaklar çıkar. Süreci `hands`, program yoklamasını ve güncellemeyi `look`
   kendi iş parçacığında yapar; pencere hiçbirini beklemez.
5. Her iş `isler/<no>.jsonl` dosyasına satır satır eklenir. Pencere açılınca işler buradan kurulur. Yazılamazsa kullanıcıya söylenir.
6. Ajan yüzlerini kendi küçük çizicimiz (`sheet.blood`) noktalara döker. Yazı tipleri uygulamanın yanındaki `fonts/` klasöründen okunur, Windows'a kurulmaz.
7. **Güncelleme:** programın en yeni sürümü üreticinin açık sayfasından, Windows'un kendi `curl`'ü ile sorulur; istekte yalnız paket adı vardır. Güncellemeyi
   programın kendi komutu yapar, Clavent dosya indirmez. Kullanıcı basmadan başlamaz, o programla iş sürerken düğme çıkmaz.
8. **Kurulum ve giriş:** üreticinin kendi komutu, kullanıcı düğmeye basınca, görünür bir konsol penceresinde çalışır. Komut ekranda yazar. Clavent pencerenin
   içini okumaz, kapanınca programı yeniden arar ve durumunu sorar. Yöntem T3 Code'un açık kaynağından öğrenildi, kod alınmadı.

## Sonuçlar
- İlk derleme ağ ister ve uzundur; sonrakiler önbellekten gelir.
- Blood sürümü değişince commit de değişir, ikisi birlikte yükseltilir.
- Yazı kutusu şimdilik tek satırdır.
