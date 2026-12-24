# ADR-0066: Legacy proot motorlarının ve `:runtime` modülünün kaldırılması

**Durum:** Kabul · **Tarih:** 2026-12-13

## Bağlam

ADR-0031 ile gömülü DSH tek ana motor oldu; A2 sohbeti, A3 görev
koşucusunu yalnız DSH'ye bağladı. Geriye kalan `:runtime` modülü (proot,
Claude Code / OpenCode kurulumu, `RuntimeManager`, `SetupRoute`) yeni
çalıştırma yolu açmıyor, yalnız eski Linux eklentisini canlı tutuyor ve
çağıranların `chatReady` kapılarını karmaşıklaştırıyordu. Kullanıcı kararı:
legacy motorlar silinir, DSH tek motordur.

## Karar

- `:runtime` modülü ve `settings.gradle.kts` kaydı silinir. `RuntimeManager`,
  `SetupRoute`, `Proot`, `ClaudeConfig`, `OpenCodeConfig`, `Direct`,
  `LoaderPatch`, `LocalProxy` ve bunların testleri kaldırılır.
- `app/build.gradle.kts` içindeki proot/Ubuntu rootfs indirme görevi
  (`fetchRuntime`) ve yardımcıları kaldırılır; DSH native ve grafik
  kütüphanesi indirme görevleri aynen kalır.
- DSH'nin kullandığı tek paylaşılan kök (`files/home`, `<filesDir>/home/uploads`)
  proot'a bağımlı değildir: `KeepAliveService` bunu doğrudan `filesDir`'den
  kurar. `/root/uploads/` ve `/root/shared/uploads/` takma adları aynı DSH
  uploads klasörüne çözülmeye devam eder.
- `McpUrls` `:mcp` içindedir (paket adı `dev.claudephone.runtime` değişmez);
  bu görev kapsamı dışındadır.
- Cihazdaki eski rootfs/transcript verisi silinmez. Eski oturumlar sonraki
  arşiv görüntüleyici işinde (A5) salt okunur açılır.
- `targetSdk 28` aynen kalır: gömülü DSH native kütüphanelerinin uygulama
  depolamasından çalışması buna dayanır (ADR-0008 gerekçesi burada geçmez,
  karar ADR-0031/A2 ile verildi).

## Sonuçlar

Tek motor kodu `:engine` + DSH istemcisi olarak kalır; `SetupRoute.chatReady`
kapıları (her zaman doğruydu, motor ayarı zaten yalnız DSH) kalkar, sohbet
hazır demektir. Teşhis ekranı artık setup durumu yerine gömülü motorun
canlı durumunu gösterir.
