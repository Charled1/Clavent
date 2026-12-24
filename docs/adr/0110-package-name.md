# ADR-0110: Paket adı `dev.clavent`

Tarih: 2026-12-23 · Durum: **kabul** (kullanıcı: "sade haliyle git"). Yedek: ADR-0062, ADR-0068.

## Bağlam
Android paket adını kimlik sayar. Ad değişince yanına yeni bir uygulama kurulur; eskisinin verisini ve Keystore anahtarlarını göremez.
İlk öneri (`docs/design/leap/tasima-oneri.md`, 12 ekranlık taşıma akışı) bir kez yapılacak bir iş için fazla bulundu ve rafa kalktı.

## Karar
- **Taşıma, bugünkü yedekle yapılır.** Eski uygulamada API anahtarları dahil şifreli yedek alınır, yenisinde açılır. Yeni ekran yoktur.
- `applicationId`, `namespace`, Kotlin paketi, sınıf ve kaynak adları, Rust kütüphanesi (`clavent_forge`) ve bağlantı şeması
  (`clavent://`) birlikte değişti. Mantık değişmedi.
- **Eski yollar çevrilir.** Geri yükleme metin dosyalarında ve tercihlerde `/data/user/0/dev.claudephone` yolunu bu kurulumun yoluna
  çevirir (`FormerPaths`). Motorun kendi sohbet kayıtları sıkıştırılmıştır ve yolu hem klasör adında hem başlıkta taşır; ikisi tutmazsa
  motor sohbeti reddeder. Onları motor açılırken `former-home.mjs` taşır. Taşınamayan sohbet yerinde kalır, sonraki açılışta yeniden denenir.
- **Eskisi okunmaya devam eden adlar:** `Download/Orion`, `.orion-trash`, mini uygulamalarda `window.orion`, uyandırma sözü "Orion".
- **Hiç değişmeyenler:** eski yedek başlıkları `ORIONBK1/2`, veritabanı, tercih ve anahtar adları, kayıtlı metinlerdeki `claude-phone/…`
  etiketleri. Kayıtlı veriyi bunlarla buluyoruz.
- **`Hardline` eski paketi de korur** (`LEGACY_OWN_PACKAGE`): eski kurulum telefonda durdukça içinde aynı sırlar vardır.
- **İki uygulama aynı anda çalışmaz.** Yenisi açılmadan önce eskisi kabuktan devre dışı bırakılır; kullanıcı kaldırana kadar geri açılabilir.

## Sonuçlar
Gelmeyenler: kablosuz hata ayıklama eşleşmesi (ADR-0063), hedeflerin ilerleme geçmişinin bir kısmı, denetim kaydı ve tanı kayıtları.
İzinler yeni uygulamaya kablodan verilir; otomatik başlatma, Shizuku izni ve son uygulamalarda kilit kullanıcınındır.

## Doğrulama
`FormerPathsTest`, `engine/test/former-home.test.mjs` (motorun kendi kayıt koduyla), öykünücüde
`scripts/backup-move-check.sh emulator-NNNN dev.claudephone.forge` (eski adla alınan yedek yeni adda açılır).

2026-12-23'te kullanıcının telefonunda yapıldı: 419 MB yedek açıldı, izinlerin hepsi kablodan verilebildi (HyperOS reddetmedi). Uygulama geri
yüklemenin sonunda kendini yeniden başlattığı için erişilebilirlik hizmeti ve bildirim dinleyicisi bağlanmadı; kapatıp açınca bağlandı.
