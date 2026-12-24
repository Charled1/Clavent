# ADR-0037: Karar modeli

**Durum:** Kabul · **Tarih:** 2026-11-27 · Eski Jev Haiku yönlendirmesinin (`ModelRouter`, `autoModel`) yerini alır.
Spec: `docs/superpowers/specs/2026-11-27-decision-model-design.md`.

## Bağlam
Ajan telefonu kullanırken her küçük kararı ana model veriyor. Ekranın tamamını okuyor, bir öğeye dokunuyor, sonra ekranı yeniden okuyor. Bu yüzden her adım yavaş ve pahalı.

Eski Jev entegrasyonu yalnız eski Claude Code yolunda mesajları Haiku'ya yönlendiriyordu. DSH sohbetlerinde çalışmıyordu ve yeni Ayarlar'da açılacak bir yeri kalmamıştı.

Kullanıcının isteği iki parçalı:
- Model değiştirme olmasın.
- Hızlı bir karar modeli ekran okumayı ve küçük kararları hızlandırsın; bu model yalnız TypeSafe değil, herhangi bir sohbet modeli de olabilsin.

## Karar
- **Yer:** karar katmanı uygulamada, `dev.claudephone.decision` paketinde. Motorda (JS) değil, çünkü kararların hepsi Kotlin'deki ekran araçlarında ve sohbet gönderiminde veriliyor.
- **Soru türleri:** `Noul` (olasılık) ve `Choice` (seçenek olasılıkları). Model yalnız yargı verir; ne yapılacağına kod (`DecisionRules`) karar verir. Soru metinleri ve eşikler tek bir dosyada durur (`DecisionQuestions`).
- **İki bağlayıcı:**
  - `SystemOneDecider`: TypeSafe, OpenRouter ya da System One uyumlu bir adres.
  - `ChatDecider`: Model servislerindeki herhangi bir servis. OpenAI chat-completions, Anthropic Messages ve OpenAI Responses biçimleri desteklenir. Sorular tek istemde gider, cevap JSON olarak gelir.
- **Hata davranışı:** zaman aşımı (1500 ms), HTTP hatası ya da okunamayan cevap → cevap yok → bugünkü davranış. Cevap yokluğu asla "hayır" yerine konmaz.
- **Gizlilik sınırı:**
  - Ön planda finans uygulaması (`Hardline.isFinancialApp`) ya da parola yöneticisi varsa karar modeli hiç çağrılmaz.
  - Ekran metni karar modeline `<untrusted>` olarak gider.
  - Karar modelinin cevabındaki hiçbir metin ana modele ulaşmaz; yalnız sayı ve seçenek adı okunur.
  - Düz HTTP yalnız bu cihaz ve yerel ağ için kabul edilir.
- **Kapsam:** karar modeli hiçbir eylemi kendisi yapmaz, onayların yerine geçmez. Bütün eylemler `PolicyEngine`'den geçmeye devam eder.
- **Ayarlar:** varsayılan kapalı. Anahtarlar şifreli `SecretStore`'da tutulur (TypeSafe için mevcut `typesafe_api_key`).
- **Bağımlılık:** yeni bağımlılık yok (`HttpURLConnection`, kotlinx.serialization).

## Sonuçlar
- Ayar açıkken ekran metni ve mesajın kısa bir kısmı seçilen servise gider. Ayarlar ekranı bunu açıkça yazar.
- Eski yoldaki Haiku yönlendirmesi kalktı; o yol her zaman seçilen modelle çalışır.
- Kayıtlı yolları yeniden kullanma (nav_paths) ayrı bir iştir (İş 4b) ve bu ADR'nin karar katmanını kullanır.
