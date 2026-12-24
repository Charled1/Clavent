# ADR-0016: Widget'ta selamlama ve öneri satırı (Glance'siz)

**Durum:** Kabul · **Tarih:** 2026-11-14 · **Önceki:** ADR-0014, ADR-0015

## Bağlam
ADR-0014 widget'ı canlı durum göstermeyen üç kısayol olarak kurdu ve "canlı durum gelirse ayrı ADR" dedi. Kullanıcı
asistanın kendisini uygulama dışında da bulmasını istedi; widget artık selamlama ve en üstteki öneriyi gösteriyor.

## Karar
- Widget klasik `AppWidgetProvider` + `RemoteViews` olarak kalır; Glance eklenmez (iki satır metin için yeni bağımlılık
  gereksiz).
- Yerleşim iki satır: üstte selamlama (gün dilimi, varsa kullanıcının adı) ve öneri satırı, altta mevcut çubuk.
  Varsayılan boyut 4×2, dikey boyutlandırma açık.
- Güncelleme yalnız iki anda: öneri motoru her yayınladığında (`SuggestionEngine.onPublish`) ve keep-alive
  servisinde gün dilimi değiştiğinde. `updatePeriodMillis=0` kalır; ayrı zamanlayıcı yok.
- Öneriler diske yazılmaz: süreç yeniyken satır "Claude'a sor" der, motor yayınlayınca dolar.
- Gizlilik: fatura ve cevapsız arama satırı genel metindir ("Bir fatura bildirimi geldi"); tutar, arayan adı
  ana ekrana çıkmaz. Haiku kartının kendi cümlesi gösterilebilir (kilit ekranı değil, kullanıcının ana ekranı).
- Satıra dokunmak yalnız uygulamayı boş sohbette açar; widget hiçbir zaman Claude'a istek göndermez.

## Sonuçlar
- Android 12+ boyuta göre iki yerleşim alır: tek hücre yüksekliğinde (eski 4×1) öneri çubuğun metni olur ve öneri varken çubuk boş sohbeti açar; daha yüksekte selamlama satırı eklenir. Android 11 ve altı her zaman iki satırlık yerleşimi alır.
- Yeni bağımlılık yok; satır seçimi `WidgetLineTest` ile testli.
