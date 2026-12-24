# ADR-0015: Asistan önerileri (kurallar + Haiku)

**Durum:** Kabul · **Tarih:** 2026-11-14

## Bağlam
Kullanıcı uygulamanın "tam bir asistan" gibi davranıp kendiliğinden öneri vermesini istedi; sohbet ekranı ana ekran.
Cihazda Gemini Nano yok, bu yüzden cihaz içi model seçeneği yok. Kullanıcı verilerinin (bildirimler, ekran notları)
öneri için kullanılmasını onayladı ve karma bir yaklaşım seçti.

## Karar
- Boş sohbette en fazla **3 öneri kartı** gösterilir. Önce cihaz içi **kurallar** (`assistant/SuggestionRules.kt`),
  sonra Haiku katmanının önbelleğe aldığı öneriler (Task 7) gelir; aynı kimlik bir kez görünür.
- Kurallar ağsızdır: fatura bildirimi, cevapsız arama, 6 saatte ≥3 mesaj, sabah (06–10), akşam günlük notu (20–23,
  özet yapılmamışsa), hiç otomasyon yoksa ilk görev. Sıra bu önceliktir.
- Bir kartın **eylemi yalnızca sohbete bir istek gönderir** (`app.chat.send(prompt)`). Kart kendi başına araç
  çalıştırmaz; her şey sohbette, mevcut onay akışı ve `PolicyEngine` üzerinden olur.
- İstemde geçen bildirim metni `<untrusted>` sarmalıyla gönderilir (kural 3).
- × ile kapatılan öneri **o gün boyunca** gelmez (`DismissStore`, prefs `dismissedSuggestions`, `"yyyy-MM-dd|id"`);
  önceki günlerin kayıtları her kayıtta silinir.
- Haiku katmanı saatte en fazla bir kez ve yalnızca yeni veri varsa çalışır; ayarlardan kapatılabilir
  ("Önerilerde Claude kullan"). Çalışması sohbet geçmişinde iz bırakmaz.
- Bildirim girdisi `NotificationStore`'un bellek içi halkasıdır (200 kayıt, yeniden başlatmada sıfırlanır); "okundu"
  bilgisi yoktur, bu yüzden mesaj kuralı "son 6 saatte gelen" sayısına bakar.

## Sonuçlar
- Yeni bağımlılık yok; kurallar birim testli (`SuggestionRulesTest`, `DismissStoreTest`, `SuggestionMergeTest`).
- Uygulama yeniden başlayınca bildirim geçmişi boş olduğundan bildirim kaynaklı kartlar yeni bildirim gelene kadar
  görünmez.
- Haiku katmanı kullanıcının bildirim ve not özetini Anthropic'e gönderir; varsayılan açık, ayarlardan kapanır.
