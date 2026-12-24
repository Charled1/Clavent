# ADR-0023: Gömülü dsh motoru ve isteğe bağlı Linux eklentisi

**Durum:** Kabul · **Tarih:** 2026-11-25 · ADR-0001 ve ADR-0008'i kısmen yerini alır.

## Bağlam

Kullanıcı proot'u yavaş ve ağır buluyor; Mika'nın gelişmiş kullanıcı deneyimini DSH'nin güçlü motoruyla birleştirmek istiyor. Claude aboneliği yalnızca resmi Claude Code CLI ile kullanılabilir. Bu nedenle varsayılan motor ile abonelik motoru ayrılmalı.

## Karar

1. **Varsayılan motor gömülü DSH'dir.** DSH-Android'in sabit commit'ten alınan prebuilt Node 24 kütüphaneleri (`libnode.so`, `libdshengine.so`, `libdshnode.so`, `librg.so`, `libdsh_flock.so`, `libdsh_pty.so`) APK'ya girer. Sohbet motoru `:engine` sürecinde JNI ile çalışır; her otomasyon görevi `libdshnode.so` ile ayrı bir çocuk süreçte çalışır. Sohbeti durdurmak görevi, görevi durdurmak sohbeti öldürmez.
2. **Telefon araçları `phone-mcp` üzerinden bağlanır.** DSH'nin kendi shell/dosya araçları da Kotlin onay katmanından geçer. `approval/request` araç argümanlarını taşır; `plugin-guard` motor içinde hiçbir shell/dosya çağrısını otomatik izin vermez. İzin ön ayarı her zaman `workspace-write`'dir; `danger-full-access` hiç gönderilmez.
3. **Hardline ve config katmanı APK tarafındadır.** Her motor başlangıcında `$DSH_HOME` altındaki yabancı `*.patch.yml` katmanları silinir, uygulama katmanı ve `profiles/android/package.json` yeniden üretilir. Motor paketi SHA256 ile doğrulanır; plugin-guard yoksa motor başlamaz.
4. **Tam onay modu görevlere uygulanmaz.** Tam onay açıkken sohbetin özel stdin JSON-RPC onayları ve normal phone-mcp çağrıları onaysız ilerler; hardline her zaman geçerlidir. **Herhangi bir görev çalışırken phone-mcp HTTP bearer çağrılarında tam onay askıya alınır**; sohbetin telefon aracı kullanıcıya sorar. Bu, PLAN §14'teki K2/Y9 kararının kullanıcı tarafından istenen tam onay moduyle bilinçli olarak değiştirilmesidir.
5. **Aynı UID güvenlik sınırı değildir.** Bir görev sohbetin bearer token'ını `/proc` veya app-private dosyalardan okuyabilir. String guard savunma derinliği olarak kalır; asıl sınır şunlardır:
   - Görev token'ı çalıştırma bitince anında iptal edilir; canlılık atomiktir ve yürütüme lease'ı revoke bekler.
   - Görev çalışırken ana token'la gelen HTTP çağrıları tam onaydan yararlanmaz.
   - Tamamlanma penceresi öncesi tüm aynı-UID PID baseline'ını tutar; reparented orphan, geç fork eden çocuk ve survivor çocukları dinamik izlenir. `/proc` okunamazsa pencere açık kalır.
   - Sohbetin görev token'ını çalıştırma süresince çalması **kabul edilen risk**tir; en fazla o görevin allow-list'i kadar yetki verir.
6. **Okuma araçları.** Sohbette `read`, `read_image`, `grep`, `glob` doğrudan çalışır (secret-path guard'i sonradır). Gözetimsiz `auto_` oturumlarında aynı araçlar uygulamaya onay isteği gönderir ve yalnızca görev allow-list'indekiler çalışır.
7. **Claude Code ve OpenCode isteğe bağlı Linux eklentisidir.** Temiz kurulumda Ubuntu indirilmez. Kullanıcı Claude Code/OpenCode seçtiğinde Ayarlar'dan Linux eklentisini kurar. Eski Claude/OpenCode sohbetleri kendi motorlarında açılır; yeni sohbetler seçilen motoru kullanır.
8. **Ortak çalışma alanı** `<filesDir>/home` dizinidir. Linux eklentisinde `/root/shared` olarak bind edilir; eski `~/workspace` taşınmaz.
9. **Model servisleri.** DeepSeek hesabı (SDK `account/*` RPC'si), DeepSeek/OpenAI/Anthropic API anahtarları ve OpenAI uyumlu özel sağlayıcılar desteklenir. Anahtar değerleri Android Keystore ile şifrelenir; config ve patch YAML yalnızca çevre değişkeni adı taşır. DSH içinde Claude abonelik OAuth'u kurulmaz.
10. **Lisans.** Yalnızca Apache-2.0/MIT kaynaklar ve prebuilt DSH-Android çıktıları kullanılır. AGPL `dsh-Go` alınmaz. Kaynak commit ve lisanslar `NOTICE` ile `third_party/dsh-android/README.md` içinde sabittir.

## Reddedilenler

- **Proot'suz musl Claude Code:** aboneliği korurdu ancak Android syscall/SELinux uyumluluğu ve destek riski yüksekti.
- **Kotlin'de ajan döngüsü:** compaction, alt ajanlar, oturum/devam ve araç yönetimini yeniden yazmak gerekecekti.
- **DSH capability socket köprüsü:** telefon araçları zaten `phone-mcp` ve `PolicyEngine` üzerinde toplanmıştı.
- **AGPL motor:** lisans uyumsuzluğu.

## Sonuçlar

+ Varsayılan sohbet için Ubuntu/rootfs indirme ve ptrace maliyeti kalkar.
+ Telefon araçları, hardline, onay ve audit motor seçiminden bağımsız kalır.
+ Claude Code aboneliği resmi CLI'da korunur.
+ APK büyür; prebuilt native kütüphaneler ve motor JS ağacı eklenir. Ölçülen release APK boyutu: **96.291.801 bayt (~91,8 MiB)**.
+ Aynı-UID süreç izleme fail-safe'tir; `/proc` okunamadığında tam onay uygulama yeniden başlatılana kadar kapalı kalabilir.
+ Motor soğuk açılış süresi cihazda ölçüldü: aktivite açılışı **906 ms**, DSH motoru hazır olma **4.365 ms** (2026-11-25, update kurulumu). İlk yanıt gecikmesi sağlayıcı girişi sonrası ölçülecektir.

## Doğrulama

- Birim: JSON-RPC, olay eşleme, onay kararları, config üretimi, token/lease yaşam döngüsü, süreç ağacı fail-closed yolları, sağlayıcı anahtarları, oturum motoru yönlendirmesi.
- JS: gerçek stage motorunda onay argümanları, otomatik izin yokluğu, hardline, dört okuma aracının görev allow-list'e yönlendirilmesi.
- Cihazda açık: temiz kurulumda ilk sohbet, DeepSeek girişi, phone-mcp aracı + onay kartı, tam onayda hardline, görev çalışırken sohbeti durdurmama, süreç ağacı timeout'u, geçmiş çekmecesi, Linux eklentisi ve soğuk açılış süresi.
