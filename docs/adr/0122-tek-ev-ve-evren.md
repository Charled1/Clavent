# ADR-0122: Tek ev ve Clavent'in evreni

**Durum:** Kabul edildi (2026-12-25). Önceki uygulama haritasının ("Mikrokosmos") yerine geçer.

## Bağlam
Açılışta üç ayrı yer vardı: Bugün sayfası, uygulama haritası ve kişisel ajanın sohbeti. Hangisinin açılacağı bir ayara
bağlıydı. Kişisel ajanın ekranında yeni sohbet düğmesi yoktu. Kişisel ajan henüz yoksa ilk açılan sıradan sohbet
sessizce kişisel ajan sayılıyordu; sohbetler bu yüzden karışıyordu.

## Karar
- Tek ev var: evren. Ortada Clavent'in yüzü (baloncuktaki çizimin aynısı), çevresindeki halkada seçili alanlar, dışarıda
  en çok kullanılan uygulamalar. Kodda adı `Universe`.
- Yüze dokununca Bugün açılır. On saniye dokunulmaz ve yazılmazsa evrene döner. Yazı varken ve ekran okuyucu açıkken dönmez.
- Uygulama hep evle açılır; açılış ekranı ayarı kalktı. Her sohbetten geri tuşu eve götürür.
- Kişisel ajan menünün en üstündeki tek sohbettir. Yalnız `openMain` onu oluşturur; sıradan sohbet ona dönüşmez.
- Bütün sohbetlerin üst çubuğu aynıdır ve yeni sohbet düğmesi hep oradadır. Menüde sohbetler güne göre başlıklanır.
- Yüz sırayla uygulamalara bakar, ışık atar; ışık varınca logo zıplar ve türünü anlatan emojisi çıkar. Yazıda adı geçen
  uygulamaya döner. Uygulamaya dokunmak yalnız yazı alanını doldurur, göndermez.
- Kareler yalnız çizim aşamasında ilerler, sakin anlarda saniyede 30'dur, sayfa görünmüyorken durur. Sistem
  animasyonları kapalıysa resim sabittir.

## Sonuç
Eski harita kodu ve kullanılmayan bulutsu çizimi silindi. Araçlar, onay kuralları ve kayıtlı sohbetler değişmedi.
Bankalar evrende görünmez.
