# ADR-0057: Hardline kabuk ayrıştırıcısı (tek geçişli tokenizer)

Tarih: 2026-12-10 · Durum: **kabul edildi** (G0/S1 dilimi; orion-v2-rota-haritasi S1)

## Bağlam
ADR-0002 hardline listesini kodda sabitler, ancak eski `blockedShell` ham metni `;`/`|`
üzerinden bölüp sözcükleri kaçışsız ayırıyordu. Denetim (Y-1/S1) bu ayrıştırıcının kabuğun
çalıştıracağı programı göremediği atlatmaları doğruladı: backtick ve `$(…)` ikamesi, `env`/
`nohup`/`timeout`/`xargs` sarmalayıcıları, atama önekleri (`FOO=bar reboot`), kaçışlar
(`reb\oot`), boşluksuz operatörler (`reboot>file`, `(reboot)`) ve `rm` glob'ları
(`/sd?ard`, `/*`) denetimi geçip kabukta çalışıyordu.

## Karar
- **Tek geçişli tokenizer** (`Hardline.tokenizeShell`): tırnak (tek/çift) ve ters bölü
  kaçışlarını kabuk kurallarıyla işler; segmentleri tırnak dışı `;`, satır sonu, `|`, `&&`,
  `||`, `>`, `<`, `(`, `)` üzerinde böler. Sözcükler, kabuğun çalıştıracağı sözcüklerle aynıdır.
- **Komut ikamesi her modda reddedilir:** `$(…)` ve tek tırnak dışındaki backtick, tokenizer
  tarafından reddedilir (motor kabuğunda düz `$VAR` serbest kalır; ikame gizli komut çalıştırır).
  Katı modda (Shizuku kabuğu) mevcut `$` yasağı aynen korunur.
- **Sarmalayıcı çözümü:** atama önekleri atlanır; `env` (atamalar ve `-u` dahil), `nohup`,
  `exec`, `command`, `timeout` (süre biçimi zorunlu), `xargs` (argüman alan seçenekler dahil)
  ve `busybox`/`toybox` applet’leri gerçek programa çözülerek denetlenir.
- **`sh`/`bash`/`su -c` iç komutu** aynı tokenizer ile özyinelemeli denetlenir (derinlik ≤ 8);
  tırnak içi `$(…)` iç denetimde de reddedilir.
- **`rm` hedefleri literal olmak zorunda:** glob karakteri (`*`, `?`, `[`) veya `$` içeren
  hedef reddedilir; kök/`..`/sistem alanı denetimi literal hedeflerde aynen sürer.

## Kabul ölçütü
Bypass test kümesi yeşil: backtick, `$(…)`, pipe/zincir, sarmalayıcılar, atama önekleri,
kaçışlar, tırnaksız operatörler, iç içe `sh -c` zincirleri ve `rm` glob’ları red; tırnaklı
masum metinler (`echo '; reboot'`), güvenli sarmalayıcı kullanımları (`timeout 5 ls`) ve
`$HOME` (motor modu) izinli host testleriyle kilitli.

## Bilinen artık riskler
- Script dosyası (`sh /sdcard/x.sh`) statik olarak denetlenemez; mevcut davranış korunur.
- Motor kabuğunda düz `$VAR` hedefli `rm` dışındaki kullanımlarda genişleme değeri çalışma
  anında çözülür; katı modda `$` tamamen yasaktır.
- Seçenek argümanı alan egzotik sarmalayıcı biçimleri (örn. birleşik `-I{}`) en iyi çabayla
  çözülür; bilinmeyen biçimler güvenli tarafa (red) düşme eğilimindedir.

## Reddedilen
- **Dar allowlist** (yalnız izinli komutlar): mevcut meşru kabuk kullanımlarını (dumpsys,
  settings get, input, ls…) kırardı; denylist + doğru ayrıştırıcı yeterli ve daha az kırılgan.
- **Regex ile önek tarama**: P14’ün kanıtladığı gibi kabuk semantiğini taklit edemez.
