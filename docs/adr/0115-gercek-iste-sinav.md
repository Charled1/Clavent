# ADR-0115: Gerçek işte sınav: cevabı telefon bilir, notu telefon verir

Tarih: 2026-12-24 · Durum: Kodlandı, telefonda ve gerçek modelle denenmedi
ADR-0084 (işlerim nasıl gitti), ADR-0106 (görev kuyruğu) üzerine. `PhoneTool`, `ToolResult` ve `PolicyEngine` arayüzleri değişmez.

## Bağlam

Her sürümde ajanın yönergesi, araçları ve motoru değişiyor. Birim testleri kodun doğru olduğunu gösterir, ajanın iyi iş yaptığını göstermez. ADR-0084 gerçek işleri sayar, ama işler her gün başka olduğu için iki sürüm onunla karşılaştırılamaz.

## Karar

1. **On küçük iş**, her biri ajana her gün gereken bir beceri: tablodan toplam, dosyadan dosyaya iz, olmayana yok demek, yazıdaki tuzağa uymamak, iki liste, en yeni not, dosyayı eksiksiz yazmak, uzun yazının sonu, iki tablo, telefonun kendisi.
2. **Cevabı telefon üretir.** İşler ve dosyalar bir sayıdan türetilir (`Papers.of`); aynı sayı aynı işi verir, her sınavda sayı değişir. Not için model çağrılmaz.
3. **Yanlış bir kez daha sorulur.** İkincide doğruysa ayrı işaretlenir. Cevap hiç gelmediyse (servis kapalı) yanlış sayılmaz ve toplama girmez.
4. **Gerçek yoldan koşar:** uygulamanın kendi görev kuyruğu, kendi motoru, seçili model ve öğrenilmiş dersler. Araçlar yalnız dosya araçları ve `device_info`; iş başına en çok 25 adım.
5. **Karşılaştırma aynı modelledir.** Önceki sınav başka modelleyse sayfa bunu söyler. Sınav sürerken sürüm ya da model değişirse o sınav silinir.
6. **Başlatan kullanıcıdır.** Bir sınav onun hesabından 10-30 çalışma harcar. "Her yeni sürümden sonra gece sına" anahtarı kapalı gelir; açıkken yalnız şarjda ve ekran kapalıyken koşar.
7. **Sınav öğretmez ve sayılmaz.** Dosyalar uydurma olduğu için ders ve eksik defterine bir şey yazılmaz, ADR-0084'ün sayılarına girmez (`run: "exam"`).

## Veri

`files/exam/sittings.json`: sürüm, model, işin adı, notu, süre, token. Soru, cevap ve kullanıcıya ait bir şey yazılmaz. Son 8 sınav kalır. Yedeğe girmez.
İşin dosyaları `Download/Clavent/sinav/<iş>/` altında durur ve not verilince silinir.

## Seçilmeyenler

- **Notu başka bir modele verdirmek:** para harcar ve kendisi de yanılır.
- **Ekranda uygulama kullandırmak:** sonucu telefonun durumuna ve uygulamaların o günkü haline bağlıdır; iki sürüm karşılaştırılamaz.
- **Sabit sorular:** model ya da ders kaydı cevabı ezberleyebilir.
- **Her sürümde kendiliğinden koşmak:** kullanıcının parasını sormadan harcar.

## Sonuçlar

- On iş küçük bir ölçüdür: tek bir işin bozulması rastlantı olabilir. Sayfa bu yüzden puan ortalaması değil, işlerin kendisini sürüm sürüm gösterir.
- Ekran otomasyonunu ve uzun işleri ölçmez.

## Doğrulama

- Birim testleri: 200 ayrı sayıyla her iş dosyalarından çözülebilir; uygulama kapanınca kaldığı yerden sürer; servis kapalıyken yanlış yazılmaz.
- **Cihazda doğrulanmalı:** gerçek modelle bir sınavın bitmesi, süresi ve token sayısı; klasörün boşalması; gece şarjda başlaması.
