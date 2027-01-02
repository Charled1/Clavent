# ADR-0141: PC'den hata bildirme ve düzeltme gönderme

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 11 ve adım 8. Kahve düğmesi için ADR-0118 aynen geçer.

## Karar
1. Pencere yalnız dört adres açar: kahve sayfası, doldurulmuş `issues/new`, benzer bildirimlerin araması ve açılan PR. Hepsi koddadır; ajan ya da dış içerik değiştiremez.
2. Hata metnini kullanıcı iki alana yazar. Clavent sürümü, Windows sürümünü, dili ve son 12 işin yalnız programını, görevini, sonucunu ve süresini ekler. Anahtar, e-posta, telefon, hesap
   numarası, klasör yolu, kullanıcı adı, proje ve ajan adları çıkarılır. Kullanıcı tamamını aynı sayfada görür, gönderme düğmesi GitHub'dadır. 2000 harfi geçen adres kısaltılır, tamamı panoya konur.
3. Düzeltme, öteki işlerle aynı yoldan gider: açık depo `katki\Clavent` klasörüne iner, yazan, testçi ve denetçi kendi kopyalarında çalışır, kullanıcı farkı görür.
4. Gönderilmeden önce `Contribution.kt` ile aynı kapılar: en çok 12 dosya ve 400 satır; yalnız metin dosyası; iş akışı, imza, sürüm, izin kapısı ve bu kapının kendisi değişemez; eklenen satırlarda,
   başlıkta ve metinde kişisel bilgi ya da anahtar olamaz. Kapı hem kartta hem gönderirken bakılır.
5. Gönderen GitHub'ın kendi programıdır (`gh`), kullanıcının kendi girişiyle. Clavent anahtar istemez, görmez, saklamaz. Yoksa kurma ve giriş düğmesi çıkar, ikisi de ayrı pencerede açılır.
6. Tek kayıt gider ve içinde yalnız GitHub adı ile GitHub'ın `noreply` adresi vardır; bilgisayardaki git ayarından ad ya da e-posta alınmaz. Aynı adı taşıyan ama çatal olmayan depoya yazılmaz. PR taslak
   açılır, kişi başına bir açık PR gider (depo sahibi dışında).

## Sonuçlar
- Temizlik tahmine dayanır, her kişisel sözü tanıyamaz. Bu yüzden metin gönderilmeden önce kullanıcıya gösterilir.
- Gerçek GitHub'a hiç PR gönderilmedi. Testler sahte `gh` ve bilgisayardaki boş depolarla koşar.
