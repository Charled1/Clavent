# ADR-0096: Açık pozisyon sınırı ayarlanır, gün başı bakiyesi uyuyan telefonda da alınır

Tarih: 2026-12-22 · Durum: kabul edildi · ADR-0024'ün H1 kuralını değiştirir, ADR-0079'un ayar listesini genişletir

## Bağlam

H1 gerçek hesapta tek pozisyona izin veriyordu ve sayı koddaydı. Kullanıcı kararı (2026-12-22): sınır 1'de sabit kalmasın,
elle ayarlansın ve ajan da yönetsin. Tek pozisyon kuralı bugüne kadar üç şeyi de örtük koruyordu: aynı sembolde ikinci emir,
üst üste binen teminat ve bütün stopların aynı gün vurması.

## Karar

1. **`h1OpenPositions` ayarı.** Varsayılan 1, sabit tavan 10. Bekleyen emir de yer tutar. Kullanıcı ayarlardan (artırırken
   cihaz onayıyla), ajan `futures_rule_propose` ile `OPEN_POSITION_LIMIT` olarak değiştirir; bildirim, geri alma ve 24 saat
   bekleme ADR-0079'daki gibidir.
2. **Sembol başına tek işlem.** Tek yönlü modda aynı sembole ikinci emir açık pozisyonu büyütür ya da eritir; reddedilir.
3. **Teminat ortaktır.** H3 yüzdesi hesabın tamamı içindir: açık pozisyonların ve bekleyen emirlerin teminatı düşülür.
4. **Günlük zarar payı ortaktır.** Yeni işlemin riski, bugünkü kayıp ve açık işlemlerin stopa kadarki kaybı düşüldükten sonra
   kalan H4 payını aşamaz. Kayma ve fonlama bu hesabın dışındadır; H4 bir garanti değil, giriş sınırıdır.
5. **Süresi dolduktan sonra bulunan dolum aynı işlemdir.** Yürütücü kaydedene kadar o pozisyon yabancı sayılmaz; önceden aynı
   işlem iki kez kaydediliyordu.
6. **Gün başı alarmı.** Beş saniyelik pencere değişmez. Telefon 23:59:45'te tam zamanlı alarmla uyanır; bakiye yine yalnız
   pencere içinde alınır, kaçarsa kullanıcı onayı gerekir.

## Sonuçlar

- Eski kayıtlı kurallar yeni alan olmadan okunur ve 1 kalır. Eski `h1_open` bulguları ekranda okunmaya devam eder.
- Aynı yöne giden altcoin'ler birlikte düşebilir; korelasyon ayrıca ölçülmez, ortak zarar payı bunu sınırlar.
