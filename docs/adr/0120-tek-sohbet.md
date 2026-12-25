# ADR-0120: Tek sohbet, iki boy

**Durum:** Kabul edildi (2026-12-25)

## Bağlam
Aynı konuşma beş ayrı yüzeyde ayrı ayrı çizilmişti: ana sohbet, baloncuğun açtığı pencere, güç tuşunun açtığı pencere,
sesli konuşma ekranı ve canlı kullanım şeridi. Yazma alanı, "şu an ne yapıyor" satırı ve onay kartı her birinde başkaydı.

## Karar
- Sohbetin iki boyu var: uygulamanın kendisi ve başka uygulamanın üstündeki küçük pencere (`SmallChat`).
- Ses ayrı bir ekran değil, sohbetin bir hâlidir. Konuşma aynı baloncuklarla (`SmallTalk`), aynı başlıkla (`ChatHead`) çizilir.
- Yazma alanı tektir (`ComposerField`): boşken mikrofon, yazı varken gönder. İş sürerken yazılan işe eklenir, uzun basmak
  durdurup gönderir. Durdur başlıktadır.
- Onayın sorusu, ayrıntısı, süresi ve düğmeleri tektir (`ApprovalBody`, `AnswerButtons`). Cevap yine `ApprovalCenter`
  üstünden gider; para ve kilit parmak izi ister. Onay kuralları değişmedi.
- Kilitli telefonda yalnız son soru ve yanıtı görünür; yetki ve model oradan değiştirilemez.

## Sonuç
Yaklaşık 1.000 satır eski çizim silindi. Ayrı sohbetler ve "yeni sohbet" olduğu gibi durur. Yeni bağımlılık yok.
