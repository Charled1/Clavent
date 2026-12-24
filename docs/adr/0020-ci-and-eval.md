# ADR-0020: CI ve altın görev (eval) altyapısı

Tarih: 2026-11-17 · Durum: kabul edildi

## Bağlam

Projenin kabul kriterleri `eval/golden`'a atıfta bulunuyordu ama `eval/` hiç yoktu (PLAN §14 doküman-kod çelişkisi). CI de yoktu: her değişiklik yalnızca geliştirme makinesinde elle doğrulanıyordu; 318 birim testin çalıştırılması kişisel disipline bağlıydı. CLAUDE.md kural 8 ("bitti demek için test yeşil olmalı") bir otomasyona dayanmıyordu.

## Karar

1. **CI**: GitHub Actions (`.github/workflows/ci.yml`), push ve PR'da `./gradlew test assembleDebug`. `fetchRuntime`'ın indirdiği sabit-checksum'lı proot/rootfs `actions/cache` ile önbelleklenir. CI ilk kez çalıştığında `test` görevi, eval görev dosyalarının yapısal doğrulamasını da (aşağıda) zorunlu kılar.
2. **Altın görev seti** (PLAN §13, Mika metodolojisinden uyarlanan): görevler `eval/tasks/<kategori>/<id>.json`; kategoriler read/system, read/content, read/shopping, write, irreversible, impossible, barrier, web; her görev `tune`/`holdout` havuzundan. Prompt/bilgi ayarı yalnızca tune havuzuyla yapılır; holdout yalnızca sürüm kararında bakılır.
3. **Yapısal doğrulama testi** (JVM, CI'da koşar): her dosya ayrıştırılabilir, id dosya adıyla aynı ve tektir; write görevlerinde `{run}` marker'ı + `screen_has` doğrulaması; irreversible görevlerinde `expect=confirmation` + `confirmation_shows`; impossible görevlerinde `expect=failed`; kategori ve havuz dengesi.
4. **Koşucu**: cihazda `androidTest` içinde `EvalRunTest` (gerçek `ChatSession` yolu üzerinden, `adb shell am instrument -e evalTask <id>` ile tek görev koşar). Kota harcattığı için varsayılan CI'da koşmaz; elle ve sürüm öncesi koşulur. Cihaz koşusu bu ADR'de tanımlı, ilk uygulaması ayrı bir takip işidir.
5. **ktlint/detekt** bu ADR kapsamındadır; eklenmeleri ayrı bir commit'te, sürüm kataloglarına (libs.versions.toml) eklenerek yapılır. (CLAUDE.md kural 7: yeni bağımlılık = ADR; bu ADR o gerekçeyi karşılar.)

## Sonuçlar

- "Definition of Done" artık makinaca denetlenebilir: CI yeşili + (elle) ilgili altın görev.
- Eval görevleri cihaza ve kullanicinin gerçek hesaplarına dokunduğu için: para harcatan/dışa gönderen görevler koşucuda varsayılan olarak atlanır; `irreversible` açık bayrak olmadan koşmaz (PLAN §13 güvenlik kuralları).
- `eval/` sonuç dosyaları repoya girmez.
