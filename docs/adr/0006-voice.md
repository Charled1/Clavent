# ADR-0006: Sesli uyandırma ve konuşma

**Durum:** Kabul · **Tarih:** 2026-11-02

## Karar
- Wake word: Picovoice Porcupine (kişisel kullanım, özel kelime, düşük güç). Alternatif: openWakeWord (ONNX).
- Mikrofon FGS'si uygulama ön plandayken başlatılır (Android 14 kısıtı), sonra ekran kapalıyken dinlemeye devam eder.
- STT: Android `SpeechRecognizer` (tr-TR); çevrimdışı seçenek whisper.cpp (P4).
- TTS: Android TextToSpeech.
- Sesli modda Claude'a ek talimat: kısa, sesli okunabilir yanıt; araç çıktılarını okumaz, sonucu söyler.
- Akış: wake word → kayıt (VAD ile bitiş) → STT → ClaudeBridge → TTS. Yüzen balona basılı tutmak da sesli modu açar.

## Sonuçlar
+ Eller serbest kullanım. − Pil; Porcupine erişim anahtarı gerekir; Türkçe wake word kalitesi denenmeli.
