# ADR-0038: Kayıtlı yollar (nav_paths)

**Durum:** Kabul · **Tarih:** 2026-11-27 · ADR-0037 karar katmanını kullanır.
Spec: `docs/superpowers/specs/2026-11-27-nav-paths-design.md`, plan: `docs/superpowers/plans/2026-11-27-nav-paths.md`.

## Bağlam
Sık yapılan işlerde (ör. "Ali'nin sohbetini aç") ana model her seferinde aynı ekranları okuyup aynı öğelere dokunuyor. Bu yavaş ve pahalı. Kullanıcı birebir dokunuşların kaydedilmesini, yazma kısmının ise modelde kalmasını istedi.

## Karar
- **Kayıt uygulamada:** `McpHandler` her telefon aracı çağrısından sonra bir `CallObserver`'a haber verir. `NavRecorder` başarılı bir sohbet turunun dokunuşlarını tutar. Öğeler sınıf, görünüm kimliği ve görünen adla bulunur; koordinat ya da e12 kimliği tutulmaz.
- **Kayıt şunlarda durur ya da hiç olmaz:** ilk yazma adımında durur; yazılan metin hiç saklanmaz. Arka plan görev çağrıları, politikanın reddettiği ya da kullanıcıya sorduğu çağrılar, derin bağlantılar, finans ve parola uygulamaları rotayı bozar.
- **Seçim:** karar modeli rotayı D4 ile aynı istekte seçer (`route` Choice + `route_any` Noul, eşikler 0.7 / 0.6). Seçilen rota sohbet turunu "yalnız sohbet" yapmaz.
- **Oynatma:** `NavReplayer` her adımı `McpHandler.call` ile yapar; politika her adımı bir model çağrısı gibi görür. Öğe yoksa, birden çoksa, uygulama farklıysa, dokunuş onay gerektiriyorsa, adım etkisizse ya da 20 adım / 30 sn dolarsa durur ve ana modele bir notla devreder.
- **Saklama:** `MemoryDatabase` v2'de `nav_paths` tablosu (`MIGRATION_1_2`, migration testi). En çok 200 rota; en eski kullanılan silinir. Ayarlar'da açma/kapama anahtarı ve silinebilen bir liste.
- **Gizlilik:** loglarda yalnız sayılar ve durma kodları; etiket ya da istek metni yok. Rotalar cihazda kalır; karar modeline yalnız uygulama adı, istek ve öğe adları gider (karar modeli zaten açıkken).
- **Yeni bağımlılık yok.**

## Sonuçlar
- Karar modeli ya da yollar anahtarı kapalıyken davranış bugünkünün aynısı.
- Ekran değiştiyse oynatma tahmin etmez, durur; ana model kaldığı yerden devam eder.
