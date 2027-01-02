# ADR-0149: Bilgisayar telefonda

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) adım 15.

## Karar
1. Arada sunucumuz yok. Telefon, bilgisayardaki Clavent'e doğrudan bağlanır: evde yerel ağ, dışarıda Tailscale. Kapı 8791. Eşleşmiş telefon yoksa ve kare gösterilmiyorsa kapı dinlenmez.
2. Eşleşme kareyle olur. Karedeki anahtar 5 dakika geçerlidir, bir kez kullanılır. Telefon bilgisayarın adını gösterip sorar. İki uçta da kilitli yerde saklanır.
3. Her söz ChaCha20-Poly1305 ile şifrelidir; anahtar karedekinden HKDF-SHA256 ile çıkar. Cevap, sorulan isteğe bağlıdır; eskisi yenisinin yerine konamaz. Yeni kütüphane eklenmedi.
4. Her buyruk artan bir numara taşır. Numara işten **önce** diske yazılır. Aynı numara yeniden gelirse iş yapılmaz, ilk makbuz verilir. Bağlantı cevabın ortasında kesilince izin bu yüzden iki kez işlemez.
5. Telefon işleri, soruları ve planı görür; cevap verir, söz ekler, durdurur, eşleşmiş projelerden birinde iş başlatır. Yeni klasöre güven, giriş ve uzun sorular yalnız bilgisayarda cevaplanır.
   Ödeme telefonda da ayrıca doğrulanır (ADR-0147).
6. Plan değişmişse eski planın onayı geçmez; telefon "değişti" der.
7. Ajan `try_on_phone` ile proje içindeki bir APK'yı önerir. Telefon indirir, özetini karşılaştırır, **kendi kartıyla** sorar, kurar, açar, yalnız o uygulamanın ekranını ve çökme kaydını geri yollar.
   Clavent'in kendi paketleri bu yoldan kurulamaz. Tam onay bu kartı geçmez. Shizuku izni yoksa o anda sorulur.
   Bu kartta geri sayım yoktur (proje sahibi): kullanıcı telefondan uzaktayken süre dolup ret sayılmasın. Ajan vazgeçerse kart kendiliğinden kalkar. Bilgisayarda cevapsız soru 30 dakika yerine 12 saat bekler.
8. Eşleşmesi silinen telefon cevap alamaz; telefon bunu "görünmüyor" diye anlatır.
9. Bilgisayar telefonda ayarlar satırı değil, kendi sayfasıdır: ekranda çalışan ajanlar görünür. Eşleşince menüde ve Ajanlar sayfasında kapısı çıkar.

## Ölçüm
2 Ocak 2027, sahte ajanlarla. Öykünücüde eşleşme, iş başlatma, soru, izin, ret, hat kesme ve yeniden bağlanma denendi; ayrı bir istemciyle 40 iş ve 80 çift cevapta hiçbir izin iki kez işlemedi.
Deneme uygulaması indi, soruldu, kuruldu, açıldı; ajan resmini aldı. Aynısı imzalı paketle Xiaomi 14T Pro'da da yapıldı; eşleşme, söz ekleme ve uygulama güncellemesinden sonra bağlı kalma da orada denendi.

## Sınırlar
- Bilgisayar açık ve Clavent çalışıyor olmalı. Bildirim, telefonun arka plan hizmeti açıkken gelir.
- Gerçek telefon denemesi ev ağından geçti; mobil veride Tailscale yolu ayrıca denenecek.
- Windows güvenlik duvarı ilk eşleşmede bir kez sorabilir.
