# ADR-0029: Motor farkında skill kataloğu ve kurulum hedefi

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

`/` paleti ve `/skill-yukle` yalnızca Claude Code köklerini (`~/.claude/skills`, `~/.claude/commands`) tarıyordu.
Gömülü DSH ve OpenCode kökleri palet görünmüyor, kurulum komutu da her zaman Claude dizinine yazıyordu.

## Karar

- `SkillCatalog` Claude, OpenCode ve DSH skill köklerini salt-okuma tarar; dizin skill'i için büyük/küçük harf
  duyarlı `SKILL.md`, Claude komutu için `.md` dosyası aranır.
- Kök dışına çıkan symlink/junction'lar reddedilir; aynı motor+içinde yinelenen adım deterministik olarak
  sözlük sırasındaki ilk yoldan seçilir.
- `/skill-yukle` açık sohbetin motoruna göre hedef seçer: Claude `~/.claude/skills`, OpenCode
  `/root/shared/.opencode/skills`, DSH `<filesDir>/home/.dsh/skills`. DSH'nin korumalı `dsh-home` dizinine yazılmaz.
- Katalog motor adına göre sıralanır ve palete birleştirilir. Kurulumdan sonra motor yeniden başlatılarak yeni
  skill'in alınması sağlanır.
- Skill içeriği kullanıcı tarafından istenen dış kaynaktan gelir; model kurmadan önce `SKILL.md` ve script'leri
  okur, şüpheli içerikte kurmaz. Skill çalıştırması normal araç politikasından geçer.

## Sonuçlar

Üç motor da aynı kullanıcı deneyimini paylaşır; yanlış motora kurulum yapılmaz. Yeni bağımlılık gerekmez.
