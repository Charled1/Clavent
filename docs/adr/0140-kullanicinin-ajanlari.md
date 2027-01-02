# ADR-0140: Yardımcı işi önce kullanıcının ajanlarına gider

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 6 ve adım 7.

## Karar
1. Kullanıcının ajanları `ekip.json` içinde durur: ad, iş, program, model, görünüş. Aynı modelden birkaç tane olabilir. Tek işe, dağıtılan parçaya ve yarışa da seçilirler.
2. Ekip boş değilse her ana ajana `give_to_agent` aracı verilir ve programın kendi yardımcıları o oturumda kapatılır: Claude Code'da `--disallowedTools`, Codex'te
   `features.multi_agent=false`, OpenCode'da kendi izin ayarı. Ötekilerde kapatma yolu doğrulanmadı; araç yine verilir. Ekip boşsa hiçbir şey değişmez.
3. Aracın sunucusu Clavent'in kendi programıdır (`--tools`), ajan onu kendisi açar. Pencereyle `masa\<satır>` klasöründeki dosyalarla konuşur: ağda dinleyen bir şey, anahtar
   ya da kapı numarası yok. İş bitince klasör silinir.
4. Eşleme Clavent'tedir: önce adıyla istenen, sonra işinde ortak sözcük en çok olan. Uyan yoksa kullanıcının kuralı: "Bana sor" (varsayılan, iş durur), "Yardımcı
   açılabilir", "Karar ana ajanın". Kime, neden gittiği Kayıt'a yazılır.
5. Yardımcı yeni oturumda, isteyenin o anki dosyalarından açılan kendi kopyasında çalışır. Yazdığı, isteyenin kopyasına birleştirilir; çakışırsa isteyeninki kalır, fark metin olarak ona
   verilir. Git yoksa aynı klasörde çalışır. Yardımcı yardımcı açamaz; bir ajanın aynı anda en çok dört yardımcısı olur; isteyen biterse yardımcıları durur.
6. Yarışta iki ile dört ajan aynı işi ayrı kopyalarda yapar. Seçilen alınır, ötekilerin kopyası silinmez.
7. Kendi kopyasında dosya yazma sorulmaz (PLAN-PC 8). `.git`, `.claude`, `.codex`, `.opencode` ve kopyanın dışı yine sorulur.

## Sonuçlar
- Programlar araçta bekleme süresini farklı tutar: Claude Code ve Codex'e iki saat verilir, ACP konuşanlara 45 saniyede "sürüyor" denir ve `agent_result` ile beklenir.
- Claude Code eklenen araçları baştan göstermiyor. Böyleyken 20 denemenin 17'si ekibe gitti, 3'ünde işi kendi yaptı. `alwaysLoad` ve sunucunun yönergesiyle 20'de 20 oldu.
