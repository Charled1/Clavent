# Ajan getirir

İstek (proje sahibi, 2 Ocak 2027): kullanıcı ayar sayfası aramaz. Bölümün ajanı, gereken şeyi sohbete kendisi getirir; bu yalnız
Binance anahtarı için değil, **her bölüm** için böyledir. Ana sayfada bölüm kartları yerine yalnız kullanıcıyı bekleyen işler durur.

Maketler: `kasa-ve-bekleyenler.html`, `alti-bolum.html`, `eksik-ve-kendi-karti.html`. Durum: tasarım; kodlanmadı.

## Kurallar
1. **Ajan kartını kendi kurar** (proje sahibi, 2 Ocak 2027). Uygulamanın verdiği 14 parçayı o işe göre dizer: başlık, yazı, durum, bilgi,
   sayı, eski → yeni, liste, tablo, önizleme, ilerleme, seçim, giriş, kaynak, düğme. HTML, kod, dış resim ve parola alanı yoktur.
   Kasa, ödeme, gerçek emir, sistem izni ve kurulum ekranını yalnız uygulama çizer.
2. Bir eşyada tek soru, tek dolu düğme. "Konuşarak düzelt" her birinde vardır.
3. Gizli bilgi doğrudan telefonun kasasına gider; modele, araç girdisine, sohbete, bildirime ve kayda girmez.
4. Geri sayım yoktur, susmak "hayır" değildir. Bekleyen iş kaydedilir; ekran, motor ve iş sırası tutulmaz. Cevap bir kez işler.
5. Cevap geç gelirse hedef yeniden bakılır. Fiyat, metin, kişi ya da dosya değiştiyse eski onay kullanılmaz, yeniden sorulur.
6. Emir ve ekrana dokunma kısa ömürlüdür: süresi geçince yapılmaz, "değişti" denip yeni haliyle sorulur.
7. Durdurma, izin geri alma, kasadan silme ve kayıtları elle düzeltme sohbetsiz de erişilir; bölüm sayfaları kalır.

## Bölümler
| Bölüm | Ajanın getirdiği |
|---|---|
| Bütçe | fiş (harcama), plan, limit değişikliği |
| Vadeli | kasa (anahtar), kol (sınır), taze fiyatlı emir |
| Yatırım | alış satış kaydı, fon yeri, hedef oran |
| Fırsat | bulunan fırsat ve aleyhindeki kanıt |
| Sağlık | ölçü aleti, ilaç saati |
| Hedefler | sıradaki adım, hedefin kendisi |
| Takvim | günün boş yerleri |
| Spor | takım seçimi, maç hatırlatması |
| Seyahat | iki üç rota, tarih |
| Sosyal | gönderinin çıkacağı hali, hesap bağlama |
| Posta | zarf: önemli ileti ve hazır cevap |
| Kod | değişikliğin özeti, GitHub girişi |
| Araştırma | sonuç ve kaynakları, kapsam seçimi |
| Belgeler | belgenin ilk sayfası, biçim seçimi |
| Kendiliğinden | gece ne yapsın, ne kadar sık |

## Kartın sınırı ve yetkisi
- **Telefonda ve PC'de yapıldı (ADR-0153).** JSON, sürüm 1, düz ve tek sütun. En çok 8 KiB, 16 parça, 6 satır × 3 sütun tablo, 6 seçenek, 2 giriş, 1 ana düğme. Her kart bir
  cümlelik düz metnini de taşır; bilinmeyen sürüm ya da bozuk kart düğmesiz düz metne döner.
- Düğme ajanın yazdığı komut değildir: uygulamanın verdiği eylem kimliğidir, adını da uygulama yazar. Dokununca yetki ve hedef
  yeniden bakılır, normal izin yolundan geçer, bir kez çalışır.
- Web, posta ve bildirimden gelen yazı kartta alıntı olabilir, eylem açamaz.
- Tam onayda kayıtlı ve ücretsiz parçalar (ilki FFmpeg) sorulmadan kurulur, sonuç söylenir. Ödeme hep sorulur.
- İş başına bir açık kart. Aynı engel ikinci kart açmaz. Kendiliğinden gelen bildirim günde en çok bir. Reddedilen öneri 14 gün susar.

## Ayarlar
- **Kendisi değiştirir:** geri alınabilir, erişimi ve ücreti büyütmeyen tercihler. Sohbette eski → yeni, Geri al ve "böyle kalsın" çıkar.
- **Sorar:** kalıcı model ya da veri yolu, arka plan, hafıza kaynağı, sağlık eşikleri, saklama süresi.
- **Yazamaz:** onay modu, kalıcı izinler, kasa ve PIN, gerçek emir anahtarı, geri yükleme. İlgili sayfayı açar.
- Telefonda `SettingBook` genişler; PC'de aynı defter yapılır.

## Eksik olan
Her bölüm eksik parçasını tek dille söyler: ne eksik, ne işe yarar, düğme, öteki yol. Tamamlanınca iş kaldığı yerden sürer;
yazma, gönderme ve ücretli parça önce hedefini yeniden bakar. Sonucu belirsiz bir işlem kendiliğinden tekrarlanmaz.

## Sıra
1. PC: FFmpeg eksikken video. Kur, kapat aç, yalnız birleştirme bir kez sürer.
2. Telefon: takvim izni eksikken boş saat; süresiz ve kalıcı bekleme. **Yapıldı** (ADR-0152). Dosya, SMS, arama, rehber ve
   takvime yazma da aynı kartı onaydan önce gösterir. Ön sayfa takvim iznini Ayarlar'a yollamadan kendisi ister.
3. Bir ayar ve bütçe planı aynı kartla. **Yapıldı**: bütçe planı (ADR-0134), ayarlar telefonda ve PC'de (ADR-0154).
4. Kasa: Binance, video anahtarı, posta. **Yapıldı** (ADR-0155), PC'de Google ve araç sunucuları.
5. Öteki bölümler, her biri gerçek bir eksikten işin bitişine kadar.
