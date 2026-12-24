# ADR-0032: Yaşam döngüsü farkında ses girişi ve sesli yanıt

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

Sesli giriş sistem `RecognizerIntent` ile dış uygulamaya açılıyor, sonuç otomatik gönderiliyor ve kısmi sonuçlar
görünmüyordu. TTS doğrudan `ChatSession` içinde oluşturuluyor; audio focus, iptal, tamamlanma ve kapatma olayları
yönetilmiyordu.

## Karar

- `VoiceController` Android `SpeechRecognizer` ve `TextToSpeech` örneklerini yalnız görünür sohbet sırasında tutar. Her dinleme
  kendi tanıyıcı nesnesini kullanır; durdurma/arka plana geçiş mikrofonu iptal eder, tanıyıcıyı yok eder, TTS'yi
  susturur ve kapatır. Geç tanıyıcı yanıtları oturum numarasıyla yok sayılır.
- Kısmi konuşma sonuçları composer'da gösterilir. Nihai sonuç otomatik gönderilmeden önce düzenlenebilir; mevcut
  hızlı sesli gönderim davranışı isteğe bağlı olarak korunur.
- TTS konuşmaya başlamadan önce geçici audio focus ister; tamamlanma/hata/iptalde focus'u bırakır. Yeni dinleme ve
  yeni konuşma başlarken karşı taraf iptal edilir (barge-in).
- TTS yalnız uygulama öndeyken çalışır; arka planda kuyruğa alınmış yanıt sessizce düşer.
- Metin Markdown işaretlerinden arındırılır ve en fazla 1.200 karakterle sınırlanır. Türkçe ses bulunamazsa cihazın
  varsayılan dili (mevcut seslerden biri değilse motorun kendi varsayılanı) kullanılır.
- Ses verisi loglanmaz. Wake word ve VAD bu dilimin dışındadır; yeni bağımlılık gerektirir ve ayrı ADR ister.

## Sonuçlar

Sesli giriş/çıkış dış uygulama geçişlerine ve kaynak sızıntısına bağlı kalmaz; müzik/arama sesiyle çakışma azalır.
Yeni bağımlılık eklenmez.
