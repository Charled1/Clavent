# ADR-0033: Yerleşik Actual Budget ve token'lı loopback köprüsü

**Durum:** Yerini ADR-0034 aldı (2026-11-26) · **Tarih:** 2026-11-25 · ADR-0018'in bütçe kaydı kararını yerini almıştı.

## Bağlam

Mevcut bütçe kaydı paylaşılan Obsidian Markdown dosyasıdır. Kullanıcı, Actual Budget'ın olgun bütçe arayüzünü
uygulama içinde kullanmak ve ajanın aynı kaydı okumasını/yazmasını istiyor. Gömülü Node 24 çalışma zamanı hazırdır;
ancak Actual sync-server `better-sqlite3` gibi yerel Node eklentileri gerektirir.

## Karar (uygulama sözleşmesi)

1. **Actual Budget resmi sync-server sürümü sabitlenir ve APK'ya gömülür.** Sunucu gömülü Node ile aynı uygulama
   UID'sinde, yalnız `127.0.0.1` üzerinde çalışır. Veri ve API önbelleği `<filesDir>/actual/` altındadır; ham finans
   verisi paylaşılan depolamaya yazılmaz.
2. **Tek dış loopback kapısı vardır.** Uygulama üretimi rastgele token ve Actual parolası Android Keystore ile
   saklanır. Köprü her istekte bearer token veya `HttpOnly` loopback çerezi ister; Actual'a yalnız kendi içinde
   `x-actual-password` başlığını ekler. Dış arayüz token'sız erişilemez.
3. **WebView Actual'ın kendi arayüzünü gösterir.** JavaScript köprüsü yoktur; yalnız loopback çerezi verilir. Ajan
   araçları Kotlin `PhoneTool` olarak kalır ve `PolicyEngine`'den geçer. Harici bir Actual MCP sunucusu kurulmaz.
   Widget/kart yalnız sunucu zaten açıksa sayı okur; kendisi sunucuyu başlatmaz veya canlı tutmaz.
4. **Mevcut `budget_*` araç adları korunur.** Okuma/yazma köprü üzerinden resmi `@actual-app/api` kullanır; doğrudan
   SQLite/CRDT dosyası yazılmaz. Düzeltme/silme beklenen tutarla korunur.
5. **Tek seferlik geçiş:** eski `Bütçe/YYYY-MM.md` plan ve kayıtları Actual'a aktarılır; başarılı olduktan sonra notlar
   yalnız isteğe bağlı özet olur. Eski notlar silinmez.
6. **Banka senkronizasyonu ve OAuth v1'de kapalıdır.** Actual yalnız yerel tek kullanıcılıdır.

## Yerel eklenti kararı

Actual 26.11.0 bağımlılıklarından `better-sqlite3` 13.2.0, `bcrypt` 6.0.0 ve `argon2` 0.45.2 doğrudan Android
NDK 28.2 clang ile `aarch64-linux-android29` hedefi için derlenir. Windows/Linux derleme makinesinde `node-gyp`
hedef OS seçimini güvenilir yapamadığı için elle derlenen komutlar `actual/scripts/build-runtime.mjs` içindedir;
Node 24.22.1 başlıkları sabit SHA256 ile indirilir. Derlenen ELF'ler `AArch64`, Android libc bağımlılıkları ve
SONAME denetiminden geçer. `minimatch` 11.0.1 override'u, migrate bağımlılığındaki bilinen moderate DoS açığını
kapatmak için kilitlenir; `npm audit --omit=dev` sıfır bulgu verir.

## Sonuçlar

- Arayüz ve ajan aynı Actual bütçesini kullanır; Markdown tablosu ikinci bir yazma kaynağı olmaktan çıkar.
- APK büyür ve resmi Actual sürümü güncellenirken native eklenti yeniden derlenmelidir.
- Loopback diğer Android uygulamalarına açıktır; token/parola tahmin edilemezliği ve Actual'in kendi oturum/rate-limit
  koruması savunma derinliğidir. Ağ üzerinden erişim yoktur.
- Actual verisi app-private olduğundan Obsidian'daki diğer asistanlar artık canlı bütçeyi doğrudan okumaz; yalnız
  kullanıcının istediği özetler paylaşılır.

## Doğrulama

- Birim: HTTP istek token göndermeden reddeder; URL yalnız loopback; tool argümanları ve beklenen tutar koruması;
  Markdown→Actual aktarımı yalnız Actual boşsa çalışır.
- JS (yeşil): Actual API eşlemesi, stale-write 409, plan/işlem güncelleme ve gelir `#template` kaydı.
- Konak entegrasyonu (yeşil): gerçek `@actual-app/sync-server` 26.11.0 üzerinde `/health` 401/200, `/month` okuma,
  yazma ve çakışmada 409 doğrulandı.
- Derleme (yeşil): Android arm64 native addon'lar NDK ile üretildi; `actual.zip` deterministik, 9.462 dosya ve
  symlink yok; SHA256 `e40e13c2a0c75e1e8938d343610dfcdd39d174f174cd761cec531e39bdad19cd`.
- Cihazda: Actual sayfası açılır, ajan eklediği işlem arayüzde görünür, uygulama yeniden başlayınca veri korunur,
  token'sız loopback isteği 401 alır, boşta sunucu durur.
