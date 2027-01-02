# ADR-0136: Ajanlar bilgisayarı Clavent'in araçlarıyla kullanır, karar modeli isteğe bağlıdır

Tarih: 2027-01-02 · Durum: kabul (proje sahibi istedi), henüz kodlanmadı · [ADR-0037](0037-decision-model.md), [ADR-0097](0097-screen-series.md) ve [ADR-0135](0135-pc-yonetici.md) üzerine. Ayrıntı: [PLAN-PC.md](../../PLAN-PC.md) bölüm 8a.

## Bağlam
PC planı ajanların bilgisayarın ekranını kullanmasını ve telefondaki karar modelini yazmamıştı. Her küçük ekran kararını ana modele sordurmak yavaş ve pahalıdır. Her CLI'ın kendi ekran aracına güvenmek de izin, durdurma ve kaydı programdan programa değiştirir.

## Karar
1. Ekran araçları Clavent'in yerel MCP sunucusundadır. Bütün CLI'lar ve botlar aynı araçları aynı izin kapısından kullanır.
2. Önce ekransız yol, sonra Windows'un erişilebilirlik bilgisi, en son görüntü ve koordinat.
3. Ekranı aynı anda bir ajan kullanır. Kullanıcı fareye ya da klavyeye dokununca ajan durur.
4. Parola alanları, parola yöneticileri, finans pencereleri ve yönetici izni penceresi okunmaz ve hiçbir modele gitmez.
5. Karar modeli telefondaki `:decision` kodudur. Yalnız olasılık ve seçenek döndürür, eylem yapmaz, onay yerine geçmez. Varsayılan kapalıdır; yokluğunda iş aynı yoldan sürer.
6. CLI planları karar modeli olarak kullanılmaz.

## Sonuçlar
- `:decision` Android'den ayrılır. Telefonun testleri aynı adımda koşar.
- Windows'u okuma yolu (yardımcı program ya da JNA) 18. adımda denenerek seçilir. Yeni kitaplık gerekirse onay istenir.
- Karar modeli açıkken ekran yazısı seçilen servise gider; ekranda yazar. Yerel modelde bilgisayardan çıkmaz.
