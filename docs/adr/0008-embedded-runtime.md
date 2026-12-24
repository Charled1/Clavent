# ADR-0008: Gömülü çalışma ortamı (proot + Ubuntu, Termux'suz)

**Durum:** Kabul — kısmen [ADR-0023](0023-embedded-dsh-engine.md) ile yerini aldı (rootfs ilk kurulumda değil, isteğe bağlı Linux eklentisi) · **Tarih:** 2026-11-02 · ADR-0001'i somutlaştırır.

## Bağlam
Kullanıcı ayrı bir Termux kurulumu değil, Dsh gibi tek uygulama istiyor. Claude Code'un Linux sürümü glibc ister;
Android bionic kullanır, bu yüzden bir Linux kullanıcı alanı gerekir. Ayrıca kendini kodlama için git/gradle/python lazım.

## Karar
- **proot:** Termux paketlerinden (`proot`, `libtalloc`, `libandroid-shmem`) build sırasında `:app:fetchRuntime` ile alınır,
  SHA256 doğrulanır, `jniLibs/arm64-v8a/lib*.so` olarak paketlenir (`libtalloc.so.2` DT_NEEDED adı yerinde `libtalloc.so`'ya çevrilir).
  Loader yolu `PROOT_LOADER` ile verilir.
- **Rootfs:** Ubuntu 24.04 base arm64 (resmi cdimage, SHA256 sabit), `assets/rootfs.bin` olarak APK içinde (çevrimdışı ilk açılış).
  İlk açılışta proot `--link2symlink` altında toybox `tar` ile açılır.
  ADR-0023 ile bu ortam varsayılan DSH motoru için gerekmez; Claude Code/OpenCode için isteğe bağlı Linux eklentisi olarak kurulur.
- **Kurulum:** apt temel paketler → Claude Code resmi `install.sh`; çalışmazsa `nodejs`+`npm` ile `@anthropic-ai/claude-code`.
  Ardından `claude mcp add -s user ... phone` otomatik.
- **Terminal:** Termux `terminal-view`/`terminal-emulator` (Apache-2.0, jitpack) ile uygulama içi PTY terminali; `/login` burada yapılır.
- **targetSdk 28:** targetSdk ≥ 29 uygulama dizininden program çalıştırmayı (W^X / SELinux) engeller; Termux da bu yüzden 28'dedir.
  compileSdk 36 kalır; yeni API'ler çalışma zamanında sürüm kontrolüyle kullanılır. Sideload için engel değil.
- Yeni build bağımlılıkları: commons-compress + xz (yalnızca build classpath).

## Sonuçlar
+ Tek APK; Termux gerekmez; çevrimdışı rootfs.
− APK ~62 MB; ilk kurulumda ~300 MB indirme (apt + Claude Code).
− Termux paket sürümleri depodan kalkabilir → `fetchRuntime` güncel index'e düşer ve uyarır.
− targetSdk 28: bazı yeni davranışlar (ör. zorunlu edge-to-edge) devre dışı; Play'e konamaz (zaten hedef değil).
