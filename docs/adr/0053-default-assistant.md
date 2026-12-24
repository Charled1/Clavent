# ADR-0053: Orion telefonun dijital asistanı (VoiceInteractionService)

Tarih: 2026-12-06 · Durum: kabul edildi · Tasarım: [orion-voice-assistant-design](../superpowers/specs/2026-12-06-orion-voice-assistant-design.md)

## Bağlam
Kullanıcı Gemini'nin yerine Orion'u istiyor: güç tuşu uzun basma / köşeden kaydırma Orion'u açsın, hangi uygulamadaysa
onun üstünde, kilit ekranında da. Android'de bu "Dijital asistan" rolüdür; her uygulama aday olabilir, seçimi kullanıcı yapar.
"Hey Google" düşük güçlü uyandırma ayrıcalıklıdır (CAPTURE_AUDIO_HOTWORD, önceden kurulu asistan), Orion kullanamaz.

## Karar
- Yeni bileşenler: `OrionAssistService` (VoiceInteractionService), `OrionAssistSessionService`, `OrionAssistSession`,
  `OrionRecognitionService`; `res/xml/orion_assistant.xml` (`supportsAssist`, `supportsLaunchVoiceAssistFromKeyguard`).
  Servisler sistemin `BIND_VOICE_INTERACTION` izniyle korunur. **Kullanıcıdan istenen yeni izin yok, yeni bağımlılık yok.**
- Orion rolü kendisi almaz. Ayarlar › Konuşma › "Telefonun asistanı" durumu gösterir ve sistemin seçim sayfasını açar.
- Platform asistanın bir tanıyıcı adlandırmasını şart koşar ve asistan seçilince varsayılan ses tanıyıcı bu olabilir.
  `OrionRecognitionService` kendini değil, kurulu başka bir tanıyıcıyı (önce Google) çağırır; böylece diğer uygulamaların
  ve Orion'un mikrofonu bozulmaz. Orion'un `VoiceController`'ı bu durumda doğrudan o tanıyıcıya gider.
- Oturum mevcut uygulamanın üstünde Orion penceresini açar (`startAssistantActivity`, API 29+). Ekran bağlamı (AssistStructure)
  modele `<untrusted>` sarmalıyla gider; şifre alanları alınmaz; loglara yazılmaz.
- **Kilit ekranı:** kilitten açılan oturumda uygulamaya dokunan ya da kişisel veri okuyan her araçtan önce sahibin doğrulaması
  istenir (Android'in kendi kilit/biyometri penceresi). Kayıtlı PIN ile otomatik açma (ADR-0042) bu oturumda kullanılmaz.
  `PolicyEngine`'e isteğe bağlı, varsayılanı boş `ownerGate` parametresi eklenir (arayüz değişikliği bu ADR ile).

## Sonuçlar
- Orion seçiliyken güç tuşu Orion'u açar; HyperOS'ta güç tuşunun "Asistan"a bağlanması gerekebilir (Ayarlar notu).
- Ses tanıma olmadığı için kilitte kişisel işler her seferinde parmak izi ister; bilgi soruları istemez.
- Tanıyıcı yönlendirmesi cihazda doğrulanmalı (HyperOS'ta varsayılan tanıyıcının gerçekten değişip değişmediği).

## Reddedilen
- DSP uyandırma (ayrıcalıklı). Kilitte otomatik PIN açma (kilidi anlamsızlaştırır). Boş tanıyıcı taslağı (mikrofonu bozar).

## Kilit ekranı: sahip kapısı (2026-12-06, kullanıcı kararı A)
- Asistan penceresi kilit ekranında açılınca `OwnerGate` kurulur. Telefon kilitliyken sohbet çağrıları (görev çağrıları hariç)
  `INFO_TOOLS` (`calendar_events`) dışındaki her telefon aracında ve motorun kabuk/dosya/okuma/uzak MCP çağrılarında
  sahibin onayını bekler: pencere "Parmak izinle onayla" düğmesini gösterir, `KeyguardManager.requestDismissKeyguard`
  sistem kilidini (parmak izi/PIN/yüz) açar. İptal ya da 60 sn yanıtsız = ret (`Refusal.OWNER_UNVERIFIED`).
- Kurulu kapı varken kayıtlı PIN ile kilit açma (ADR-0042) hiç çalışmaz; görevler için de. Sahip telefonu kendisi
  açınca (`ACTION_USER_PRESENT`, Orion'un kendi açması değilse) ya da pencere kilitsizken açılınca kapı kalkar.
- `PolicyEngine` ve `DshApprovals` yalnızca varsayılanı `null` olan bir kurucu parametresi aldı (`ownerGate`);
  `check()` imzası değişmedi.
- Bellek: motor kayıtlı belleği isteme kendiliğinden eklemiyor; bellek `memory_*` telefon araçlarıyla okunuyor ve bunlar
  kapıdan geçiyor. Cihazda doğrulanmalı: kilitliyken "benim hakkımda ne biliyorsun" kişisel bilgi döndürmemeli.
