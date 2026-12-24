# ADR-0041: Rehber okuma aracı

Tarih: 2026-11-29 · Durum: kabul edildi

## Bağlam
"Annemi ara", "Ahmet'e mesaj at" gibi isteklerde Orion numarayı bilmiyor; tek yolu Kişiler uygulamasını ekrandan
kurcalamak (yavaş, kırılgan, erişilebilirlik ister; kural 4: ekran otomasyonu son çare). Arama ekranını numarayla açmak
zaten var (`app_open` + `tel:`; arama yapılmaz, kullanıcı tuşa basar).

## Karar
- Yeni araç `contact_find(name)`: Android kişi sağlayıcısından (`ContactsContract.CommonDataKinds.Phone`) ada göre
  en çok 5 kişi ve numaralarını okur. Risk READ, grup `contacts`; PolicyEngine'den geçer.
- Eşleştirme Kotlin'de: Türkçe küçük harf + aksan atma; sorgudaki her kelime adın bir kelimesinin başı olmalı
  ("anne" → "Annem", "ahmet" → "Ahmet Yılmaz"). Tam ad eşleşmesi öne. Aynı numara (yalnız rakamlarla) tekrar etmez.
- İzin: `READ_CONTACTS` (çalışma zamanı). Ayarlar > Asistan > "Rehbere erişim" satırı ister (varsayılan kapalı);
  kapatmak uygulama ayarlarını açar. İzin yoksa araç "izin yok" metni döner.
- Sonuç `<untrusted source="contacts">` içinde (adları başkası yazmış olabilir).
- Arama: araç açıklaması Orion'u `app_open uri=tel:<numara>`'ya yönlendirir (numara yazılı arama ekranı). `CALL_PHONE`
  istenmez, otomatik arama yok. Birden çok kişi/numara varsa Orion kullanıcıya sorar.
- Yazma yok (kişi ekleme/silme kapsam dışı). Yeni bağımlılık yok.

## Sonuçlar
- Eşleşen kişilerin ad ve numaraları model sağlayıcısına gider (takvimdeki gibi); erişim kullanıcı açınca başlar.
- Mesaj/WhatsApp akışları da numarayı buradan alabilir (`wa.me/<numara>`).
