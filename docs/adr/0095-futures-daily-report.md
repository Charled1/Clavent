# ADR-0095 · Vadeli günlük performans raporu

Her İstanbul günü için etkin hesabın raporu gece yarısından sonra kendiliğinden yazılır. Vadeli ekranında
Günlük ve Dersler'in yanındaki **Rapor** sekmesi gösterir, ajan aynı rakamları `futures_daily_report` ile okur.

## Karar

**Rakamları uygulama sayar, model yazmaz.** Rapor kayıtlı işlemlerden, önerilerden ve strateji adımlarından
hesaplanan kod ve sayılardır. Metni ekran uygulamanın dilinde, ajan kullanıcının dilinde kurar. Model çağrısı,
ağ isteği, bildirim, balon, kart, kural veya ayar değişikliği yoktur.

**Zamanlama.** Arka plan döngüsünün `FUTURES_REPORT` işi yazar. Yalnız raporu eksik bir gün varken ya da kayıtlar
değişip son bakıştan bir saat geçince çalışır, bu yüzden tarama kapalıyken ve açık pozisyon yokken de gün raporsuz
kalmaz. `LearningLoop` içine konmadı: o döngü bu durumda çalışmaz ve model çağrısı başlatabilir. İlk yazım 00.10'dan
sonradır. Telefon kapalı kaldıysa son 7 gün sırayla tamamlanır. Sekme açılınca da eksik gün yazılır.

**Tek satır.** Rapor `journal` tablosunda `daily-report-<hesap>-<gün>` anahtarlı satırdır. Yeniden çalışma satırı
değiştirir, ikinci satır eklemez. Şema değişmediği için `futures.db` göçü yoktur. Binance bir kapanışı geç
doğrulayabildiğinden son iki günün rakamları güncellenir. İddia ve sonucu ilk yazıldığı gibi kalır.

Hiçbir işlem, öneri ve tarama olmayan güne rapor yazılmaz.

## Rakamların anlamı

- Gerçek (ya da demo) hesap, sanal portföy ve deneyler ayrı bölümdür ve toplanmaz. Etkin hesap raporun yazıldığı anda
  seçili olandır. Diğer hesabın eksik günleri, ona geçilince yazılır.
- Net sonuç, o gün kapanan ve sonucu bilinen işlemlerin tamamıdır. Sonucu kesinleşmeyenler sayılır, toplama girmez.
- **Maliyetler.** Binance'in kaydettiği komisyon ve fonlama ile tahminler ayrı yazılır. Gerçek işlemi uygulama
  kapattıysa kapanış komisyonu ücret ayarından hesaplanmış tahmindir. Kısmi satışta bu tahmin sonuçtan ayrılamaz ve
  eksik sayılır. Sanal işlemde ücret ve kayma, işlemin kendi sonucundan çıkarılır. Bugünkü ücret ayarı geçmişe
  uygulanmaz. Kayıt yoksa sıfır değil "kayıt yok" yazılır. Sekiz saatlik bir fonlama anını açık geçip fonlama kaydı
  olmayan işlemler ayrıca sayılır. Bazı sözleşmeler daha sık fonlanır, o yüzden bu sayı alt sınırdır.
- **Hatalar:** −1,25R ve altındaki kayıp, planlanandan en az 10 baz puan kötü giriş, doğrulanamayan stop, uygulanamayan
  plan adımı, gönderilemeyen emir, günlük zarar sınırı.
- **Gereksiz işlem adayları:** zarardan sonra bir saat içinde aynı coin ve yöne dönüş, maliyetin sildiği kazanç, kapının
  uyardığı ve zarar eden işlem. Bunlar adaydır. Sonucu kötü olan her işlem gereksiz değildir. Deneyler ve kapının
  reddettiği sanal işlemler bu listelere girmez.
- **Zayıflama:** aynı kurulumun ya da Clavent stratejisinin son 10 işlemi zararda ve önceki 10 işlemden kötüyse.
  Strateji hakeminin o günkü geri alma ve zarar nedeniyle durdurma kararları da yazılır. Stratejiler hesaba bağlı değildir.
- **Kaçırılan kararlar:** ADR-0093 sayımı, yalnız o gün sonuçlanan elenmiş fikirlerle.

## Yarının hipotezi

Rapor bir iddia seçer: zayıflayan kurulum, zarardan sonra dönüş, elenen fikirler ya da temel soru (işlemler maliyetten
sonra kazandırıyor mu). Yalnız ertesi gün ve sonrasında açılan en az 5 işlem sınar; iddianın dayandığı işlemler sayılmaz.
İddia bu sayıya ulaşılana ya da 7 gün dolana kadar sürer, sonucu sonraki raporda görünür. Beş işlem kanıt değildir;
rapor bu yüzden hiçbir kuralı değiştirmez ve ajan tek rapora dayanarak kural değiştirmez.

## Sonuçlar

- Rapor satırları `journal` ile yedeklenir ve silinmez. Günde yaklaşık 2 KB büyür.
- Rapor eksik eşitlemeyi gidermez. Gerçek hesap o gün eşitlenmediyse sonuç sonraki eşitlemeden sonra düzelir.
- Sanal portföy gün içinde sıfırlanırsa önceden kapanmış işlemler raporda kalır, açık kalanlar sayılmaz.
