# ADR-0054: Sesle araya girme (sesli mod)

Tarih: 2026-12-06 · Durum: kabul edildi (ses tasarımı 2026-12-06 dilim 4; kullanıcı "başla")

## Bağlam
Sesli modda Orion konuşurken kullanıcı ancak ekrana dokunarak susturabiliyor. Tasarım: "Orion konuşurken kullanıcı
konuşursa susar ve dinler". Android `SpeechRecognizer` konuşma sırasında açılamaz; açılsa Orion'un kendi sesini duyar.

## Karar
- Yalnız sesli mod açıkken ve Orion konuşurken mikrofon `AudioRecord` ile dinlenir: kaynak
  `VOICE_COMMUNICATION`, varsa `AcousticEchoCanceler` ve `NoiseSuppressor` açık, 16 kHz mono.
- Konuşma algılama: **Silero VAD** (int8 ONNX, 213 KB, MIT), sherpa-onnx 1.13.8 içindeki `Vad` ile (ADR-0052'deki
  AAR; yeni kitaplık yok). Model `assets/silero_vad.int8.onnx`, SHA-256
  `c36d490aff5ab924ca6c7aeec4d8f6bd3d22db6fa17611b9c5b17eae58ac3a20` (k2-fsa `asr-models` sürümü), testte sabit.
- Karar kuralı (`BargeInDetector`): konuşmanın ilk 500 ms'i sayılmaz (Orion'un kendi sesinin başı, yankı engelleme
  oturana kadar); sonra 320 ms kesintisiz olasılık ≥ 0,6 tetikler, bir kez.
- Tetiklenince Orion susar (dokunuşla aynı), araya girme mikrofonu kapanır, ardından tanıyıcı açılır. Onay kartı
  okunurken kartın kendi dinlemesi başlar.
- Ayarlar › Konuşma › Sesli mod: "Sesle araya girme", varsayılan açık.
- ADR-0032 korunur: mikrofon yalnız ön planda ve yalnız konuşma sürerken açık; ses kaydedilmez, saklanmaz, loglanmaz.

## Cihazda doğrulanacak
- Orion'un kendi sesi (hoparlör, yüksek ses) yanlış tetikleme yapıyor mu; yapıyorsa eşik/ısınma ayarı.
- Tetiklemeden dinlemeye geçişte ilk sözcükler kayboluyor mu.

## Reddedilen
- Yalnız ses düzeyine bakmak: Orion'un yankısını konuşmadan ayıramaz.
- Konuşma sırasında `SpeechRecognizer`: aynı anda açılamıyor, Orion'u da metne çevirir.
- Ten VAD: daha küçük ama Silero daha yaygın denenmiş; ikisi de aynı AAR'da, gerekirse değiştirilir.

## Ek (2026-12-17): kesintisiz diyalog
- Yanıt, model yazarken cümle cümle okunur (`SpokenTurn`, `SpeechQueue`). Tek kısa cümle durum satırı olabileceği için
  "her adım" düzeyi dışında okuma ikinci tam cümlede ya da tur bitince başlar.
- Cümleler tek konuşma oturumunda okunur (`VoiceController.speak(hold = true)`): ses odağı ve araya girme mikrofonu cümle
  aralarında açık kalır, 500 ms ısınma yalnız bir kez olur.
- Yanlış kesinti: sesle kesilen yanıtta 2,5 sn içinde söz duyulmazsa kesilen cümleden devam edilir.
- Arama ya da uygulamadan çıkış okumayı tümden bitirir; mikrofon kendiliğinden açılmaz.
- "Tamam Clavent" Live'ı kapatır; sessizlikte dinleme 10 sn sürer; hatayla biten tur hatayı okur.
- Cihazda doğrulanmalı: ilk sesin süresi, hoparlör yankısıyla yanlış kesinti, kesinti sonrası ilk sözcükler.
