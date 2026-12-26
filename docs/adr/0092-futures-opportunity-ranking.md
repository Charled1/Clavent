# ADR-0092 · Tarama adaylarını sıralama

> 10 benzer kapanış şartını [ADR-0128](0128-dort-ajan-oyu.md) değiştirdi (2026-12-26).

Tarayıcı izleme listesini ön elemeden geçirir. Günlük analiz hakkı kısıtlıysa son kapanmış
saatin yaklaşık USDT hacmi yüksek coinler önce incelenir. Kota aşılmaz. Tarama kimliği, hesap,
coin ve yön doğrulanır. Her analiz tek aday verebilir. Başarısız veya yarıda kalan analiz
otomatik emir oluşturamaz. Analizler tamamlanana kadar adaylar işlem yapılamayan SKIPPED
durumundadır. Gerekiyorsa sanal takip sürer.

Sıralama aynı hesap, sembol, yön ve kurulumdaki son 100 farklı kapanışı kullanır. En az 10
gerçek sonuç varsa bunlar, yoksa güncel sanal portföyde en az 10 uygun sonuç gerekir.
Gerçek karşılığı bulunan sanal işlemler elenir. Deneyler, gölgeler, kalite engeli alanlar
ve mutabakatı belirsiz işlemler örneğe girmez. Eşikler ilk deneme varsayımlarıdır.

Teklif tutarını iki yönde de karşılayabilen en çok 60 saniyelik defter gerekir. Son kapanmış
saatte ters veya bilinmeyen rejim elenir. Tahmin, iki değerin küçüğüdür.

- Her kazancı yeni hedefin komisyon sonrası R değeriyle sınırlayan geçmiş net ortalama,
  eksi ilave makas, defter kayması ve plan süresince olumsuz fonlama stresi.
- Beta(1,1) kazanma tahminiyle hedef ve stopun ağırlıklı getirisi, eksi komisyon ve aynı stres.

Puan için tahminden ortalamanın standart hatası, yatay rejimde ayrıca 0,10R ve şokta
0,25R düşülür. Yalnız pozitif puanlar yarışır. Eşitlikte sembol sırası kullanılır.
Seçim emir garantisi vermez. Kaydedilen teklif, hesap, süre, otomatik yetki ve emir kapısı
yeniden kontrol edilir. Seçim başarısız olursa aynı turda bir sonraki adaya geçilmez.
Sohbet önerileri ve bağımsız olarak çalışan kanıtlanmış stratejilerin sinyalleri bu
tarama grubuna dahil değildir.
