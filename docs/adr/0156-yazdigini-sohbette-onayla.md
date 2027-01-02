# ADR-0156: Ajanın yazdığı araç ve beceri sohbette onaylanır

Durum: kabul · 2027-01-02 · Kullanıcı kararı ("her bölüm ajan tarafından sohbetten yönetilsin")

## Sorun
Ajan bir araç (ADR-0109) ya da beceri yazınca sohbette bir satır çıkıyor, onay için Ayarlar'da iki kat içeri giriliyordu.

## Karar
1. O satırın yerine kart çizilir: ne yaptığı, nerelere ulaştığı, kaç denemenin tuttuğu; "Kullan", "İçine bak" ya da "Tamamını oku", "İstemiyorum".
2. Kart durumu **saklandığı yerden** okur, sohbetten değil. Eski sohbette ve yeniden açılışta doğru olanı gösterir; karar verilince tek satıra iner.
3. "Evet" ekrandaki metnedir: araçta işaret (`mark`), beceride özet (`hash`) değişmişse onay geçmez, kart bunu söyler.
4. Evetten sonra iş kendiliğinden sürer; araya yeni bir soru girdiyse eski iş yeniden başlamaz.
5. Model kendi yazdığını onaylayamaz; onayı yalnız kart ve Ayarlar'daki sayfalar verir. Tam onay da bunu kendiliğinden geçmez.
6. Arka planda yazılanlar eskisi gibi bildirilir ve Ayarlar'da bekler.
7. Beceri kartı beceriyi açarken motoru yeniden başlatır; bu yüzden Clavent çalışırken düğme kapalıdır.

## Denendi (emülatör, sahte model, 2 Ocak 2027)
- İlk denemede kart çıkmadı: az kullanılan araçlar `tool_run` ile çağrılıyor ve sohbet onları bu adla görüyordu. Motorun olayları artık
  aracın kendi adını ve değerlerini taşıyor; kart, adım cümleleri ve "ne yaptım" bilgisi bu ada bakar.
- Düzeltmeden sonra "bana bir beceri yaz" → kart çıktı. "Kullan" düğmesi canlı sohbette denenmedi, yalnız testle denendi.
