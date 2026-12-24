# ADR-0098: Uzun işte dağılmama: eski ekranlar, istek ve ikinci bakış

Tarih: 2026-12-22 · Durum: kabul edildi · ADR-0081, 0082, 0084 ve 0097 üzerine kurulur

## Bağlam

Kullanıcı isteği: "bir işi yaparken aptallaşmasın." Liste, özdenetim ve dersler vardı; uzun telefon işinde dört açık kalmıştı:

- Her ekran okuması konuşmada öğe öğe kalıyordu. On ekran sonra modelin okuduğunun çoğu artık olmayan ekranlardı.
- İstek en başta duruyor, her adımda uzaklaşıyordu. Görev listesi yoksa sıkıştırmadan sonra da hatırlatılmıyordu.
- Özdenetim sonucu belirsiz çağrıları sorar; isteğin hiç denenmemiş bir parçasını göremez.
- Deneyde bulundu: döngü koruması 5 dakika içinde aynı biçimli 9. dokunuşu reddediyordu, dokunuşlar nereye giderse gitsin.

## Karar

1. **Eski ekranlar metinlerine kısaltılır** (`plugin-guard/focus.js`). Son iki ekran bütün kalır; daha eskilerde öğe kimliği, konum ve
   görünüm adı atılır, yazılar ve işaret durumu kalır (en çok 1200 karakter). `<untrusted>` sarmalı, aracın kendi cümlesi ve sonuç
   satırı değişmez. `collect` listeleri ekran sayılmaz, kısaltılmaz. Kısaltma, istek başını değiştirip sağlayıcı önbelleğini
   bozduğu için ancak 16.000 karakter kazanç birikince toplu yapılır. Tam sonuç oturum kaydında kalır; yöntem DSH'nin kendi budayıcısıyla aynıdır.
2. **İstek yeniden gösterilir.** Her 12 araç çağrısında ve sıkıştırmadan sonra kullanıcının kendi sözleri ve iş sırasında
   ekledikleri tek notla gelir. Ekrandan gelen sarmalı metin bu nota giremez.
3. **İkinci bakış** (`plugin-guard/review.js`). En az 6 araç çağrılı iş "bitti" diye kapanırken (üç ya da daha çok parçalı istekte en az
   3) aynı model ayrı bir istekte, araçsız ve konuşmayı görmeden sorulur: istenen neydi, gerçekte ne yapıldı, ne eksik? Bulduğu, çalışan
   modele bir kez soru olarak döner.
   - Tur başına en çok bir kez; ikinci kez engellemez, hiçbir şeyi onaylamaz.
   - 20 sn içinde cevap yoksa, cevap JSON değilse, hata ya da bütçe aşımı varsa iş bugünkü gibi kapanır.
   - Cevabında eksiği kendi söyleyen ya da kullanıcıya soru soran iş sorulmaz. Harcanan token bütçeye ve işin kaydına yazılır.
   - Denetçiye giden kayıt aynı sağlayıcıya zaten gitmiş veridir. Bulgular kısaltılır, işaretleri atılır, talimat değil soru diye verilir.
4. **Yeni ekran ilerlemedir.** Dokunuş bu turda görülmemiş bir ekran getirdiyse "aynı biçimde yine denedi" sayaçlarından düşer. Aynı
   ekranlar arasında dönmek, yalnız rakamı değişen ekran (saat, sayaç) ve ekran göstermeyen sonuç eskisi gibi sayılır. Aynı çağrıyı
   tekrarlama, dakikada 20, turda 40 çağrı ve 120 adım sınırları değişmez. Bu, ADR-0084'ün "ekran araçları kapsam dışı" kuralını daraltır.
5. **Yeniden yazılan sonuç yeni sonuç sayılmaz.** Özdenetim, devam ve `DshEventMapper` bu kopyaları atlar. DSH'nin kendi
   budaması da aynı kopyaları yazıyordu: eski bir belirsizliği yeniden açabiliyor, sohbette adımın tam metnini kısasıyla değiştirebiliyordu.

## Ölçüm

Harness deneyine (ADR-0084) 14 ekranlı bir gezi görevi ve işin son parçasını unutan bir betik model eklendi (56 koşu):

| | Doğru | Yanlış "bitti" | Bitmedi |
|---|---|---|---|
| Önce | 45 | 2 | 9 |
| Sonra | 52 | 0 | 4 |

- 14 ekranlı görevi önce hiçbir model bitiremiyordu (döngü koruması); sonra yedide beşi bitiriyor.
- Kısaltma gezi görevlerinde gönderilen metni %0–15 azaltıyor; kazancı daha uzun işlerde büyür. Modelin dikkatine etkisi deneyde ölçülemez.
- Deneydeki denetçi kaydı kusursuz okuyan bir betiktir. Gerçek modelin ne kadarını yakaladığı ve kaç kez boşuna sorduğu telefonda görülecek.

## Sonuçlar

+ Uzun telefon işi, her adımı yeni bir yere gidiyorsa kesilmez.
− İkinci bakış uzun işin sonuna bir model çağrısı ekler (birkaç saniye beklenir, telefonda ölçülecek).
− Kısaltılan ekranda sonradan gerekecek bir öğenin yeri yoktur; model ekranı yeniden okur.
− Yalnız rakamı değişen sayfalarda gezen dürüst iş yine sınıra takılabilir.

## Cihazda doğrulama

1. Çok parçalı bir iş ver (üç alarmı oku, iki ayarı söyle, hesap yap). Bütün parçalar cevapta olmalı.
2. 10'dan fazla ekran gezen bir iş ver. "Aynı biçimde çağrıldı" reddi çıkmamalı; motor günlüğünde `older screen(s) shortened` görünmeli.
3. Motor günlüğünde `second look at … finding(s) in … ms` satırlarının süresine ve bulgu sayısına bak.
