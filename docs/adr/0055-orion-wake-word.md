# ADR-0055: "Orion" diye uyandırma

Tarih: 2026-12-06 · Durum: kabul edildi (ses tasarımı 2026-12-06 dilim 4: "Ayarlar'da anahtar, varsayılan kapalı;
açıkken kalıcı mikrofon bildirimi"; kullanıcı "onu da yap")

## Bağlam
Asistan bugün güç tuşu, harita ve uygulama içinden açılıyor. Kullanıcı eller serbestken "Orion" diyerek açmak istiyor.
"Hey Google" gibi DSP'de çalışan bir uyandırma mümkün değil (tasarımda anti-hedef); işlemcide küçük bir model gerekir.

## Karar
- Ayarlar › Konuşma › Sesli mod: **"Orion" diye uyandır**, varsayılan **kapalı**. Açılırken mikrofon izni yoksa istenir.
- Açıkken `WakeWordService` ön plan servisi (`foregroundServiceType="microphone"`,
  `FOREGROUND_SERVICE_MICROPHONE`; **yeni izin**) kalıcı bildirimle çalışır; bildirimde "Kapat" ayarı kapatır.
- Model: sherpa-onnx resmi `sherpa-onnx-kws-zipformer-gigaspeech-3.3M-2024-01-01` (Apache-2.0; arşiv SHA-256
  `f170013b4716e41b62b9bfd809687c207cef798ef9bc6534d524e17af9b6561a`, k2-fsa `kws-models` checksum.txt ile aynı).
  `-mobile` sürümü kullanılmaz: kodlayıcısı 1.13.8 ile onnxruntime Reshape hatasında çöküyor (telefonda ve PC'de
  resmi `sherpa-onnx-keyword-spotter` ile doğrulandı, 2026-12-06).
  Kodlayıcı/birleştirici int8, çözücü ve tokens `assets/kws/` altında (6 MB), SHA'lar testte sabit. Çalıştırıcı
  ADR-0052'deki AAR'ın `KeywordSpotter`'ı; yeni kitaplık yok.
- Anahtar sözcük `assets/kws/keywords.txt`: model İngilizce BPE ile eğitildi; "Orion" birkaç token yazımıyla
  (`▁OR I ON`, `▁O RI ON`, `▁OR ION`) tanımlı, hepsi `@ORION`. Eşikler sherpa varsayılanı; cihazda ayarlanır.
- Duyulunca güç tuşuyla aynı yol: `AssistSheetActivity` açılır; kilitliyse `OwnerGate` kurulur (ADR-0053), kişisel
  işler parmak izi ister. Uygulamanın kendi penceresi ya da sesli modu açıkken, ya da Orion'un sesi/tanıyıcısı mikrofonu
  kullanırken dinleme durur (`WakeWord.shouldListen`).
- **ADR-0032 değişikliği:** "mikrofon yalnız ön planda" kuralının tek istisnası bu anahtardır. Ses yalnız bellekte
  akar; kaydedilmez, ağa gitmez, loglanmaz.

- Çökme koruması: yerel bir çökme yakalanamaz; dinleyici açılışta "çalışıyor" işareti koyar, 3 sn sağlıklı çözümden
  sonra kaldırır. Bir sonraki başlangıçta işaret duruyorsa önceki çalışma çökmüştür; anahtar kendini kapatır, uygulama
  döngüye girmez.

## Cihazda doğrulanacak
- Türkçe "Orion" söylenişini yakalama oranı ve yanlış uyanma (TV, konuşma); gerekirse eşik ve token yazımları.
- Pil: bir saatte tüketim; HyperOS arka planda mikrofonu susturuyor mu (gizlilik göstergesi yeşil nokta sürekli yanar).
- Kilit ekranında uyanma: pencere açılıyor, kişisel işte parmak izi istiyor.

## Reddedilen
- Sürekli `SpeechRecognizer`: Google'a sürekli ses gider, pil ve bildirim sesi.
- Modeli indirme: 5 MB için ayrı indirici ve hata yolu; APK'da gelmesi çevrimdışı ve basit.
- Varsayılan açık: kalıcı mikrofon ve pil, kullanıcının bilerek açması gereken bir karar.
