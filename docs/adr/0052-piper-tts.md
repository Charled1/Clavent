# ADR-0052: Piper okuma sesi (cihazda Türkçe TTS)

Tarih: 2026-12-07 · Durum: kabul edildi, uygulanıyor (kullanıcı onayı: tasarım turu 5 soru 7.2 "ekleyelim";
tur 5b 7.1 "doğrudan indirilebilir, wifi şart değil"; 2026-12-06 güncellemesi Mika yaklaşımı, "ok o zaman")

## Bağlam
Bugün yanıtlar Android'in kendi `TextToSpeech` sesiyle okunuyor (ADR-0032). HyperOS'ta Türkçe ses cihaza göre değişiyor;
kullanıcı daha doğal bir Türkçe ses istiyor. Piper'ın Türkçe sesleri var (her biri yaklaşık 60 MB ONNX modeli).

## Karar
- Çalıştırıcı: **sherpa-onnx 1.13.8** Android AAR (Apache-2.0, k2-fsa). Maven Central'da yok; resmi sürümün statik
  ONNX Runtime bağlı AAR'ı `app/libs/` altına konur, SHA-256 `app/libs/README.md` içinde sabittir (Mika,
  github.com/wangzan101/Mika, aynı yolu izliyor). Yalnız `arm64-v8a` paketlenir. **Yeni bağımlılık.** 2.x kullanılmaz: 2.0.0 yerleşik espeak-ng
  fonemleyicisini kaldırdı, Piper metni okuyamıyor (cihaz denemesi 2026-12-06). 1.13.8 onu içeren son sürüm.
- Ses: **Piper · Fahrettin** (`tr_TR-fahrettin-medium`, CC0). Dfki sesi CC BY-NC-SA olduğu için eklenmedi.
- Model arşiv olarak değil, tek tek ham dosya olarak indirilir: `tr_TR-fahrettin-medium.onnx` (63 MB), `tokens.txt`
  ve espeak-ng-data'nın yalnız Türkçe alt kümesi (phontab, phonindex, phondata, intonations, tr_dict, lang/trk/tr;
  yaklaşık 700 KB). Kaynak Hugging Face `csukuangfj/vits-piper-tr_TR-fahrettin-medium`, commit `ec73b891` sabit;
  dosya adı, boyut ve SHA-256 `voice/PiperCatalog.kt` içinde. Arşiv açıcı gerekmez.
- İndirme ilk seçimde başlar (mobil veride de; kullanıcı kararı), `filesDir/tts/<ses>/` altına yazılır. Her dosya
  `.part` olarak iner, akarken SHA-256 hesaplanır; eşleşmezse silinir, eşleşirse yerine taşınır.
- İndirme bitmeden, model yüklenemezse ya da kitaplık bu ABI'de yoksa Android sesi kullanılır; okuma hiçbir zaman
  sessiz kalmaz.
- Ayarlar › Konuşma: "Okuma sesi" — Android sesi / Piper; indirme yüzdesi, "Dinle" örneği, sil.
- `VoiceController` ses kaynağını seçer; odak, ön plan kapısı ve kesme kuralları (ADR-0032) aynen kalır.

## Lisans notu
sherpa-onnx yerel kitaplığı fonem için espeak-ng (GPL-3.0-or-later) içerir. Tek kullanıcılı sideload için sorun yok;
açık kaynak yayından önce uygulama lisansının GPL-3 ile uyumu ayrıca karara bağlanır. Ayrıntı: `NOTICE`.

## Birleştirmeden önce doğrulanacak
- APK büyümesi (release, yalnız arm64).
- Xiaomi 14T Pro'da ilk ses gecikmesi ve bellek (release kurulumuyla).

## Reddedilen
- Yalnız Android sesi: kullanıcı Piper'ı seçti.
- Bulut TTS: ses metni cihazdan çıkar; gizlilik ve maliyet.
- Maven Central bağımlılığı: sherpa-onnx orada yayımlanmıyor.
- `.tar.bz2` arşivi: açmak için ek kitaplık gerekirdi; ham dosyalar aynı içeriği SHA ile doğrulanmış verir.
