# ADR-0104 — Spor kaynaklarını ajan yönetir

23 Aralık 2026 · Kişisel kurulum · ADR-0046, ADR-0067 ve ADR-0076 ile birlikte okunur.

## Karar

> Değişiklik (2026-12-24, kullanıcı): telefonla herkese açık sürüm aynı APK'dır, bayrak artık verilmez; spor kaynağını ajan kurar.

Kullanıcının kendi cihazı için derlemeye `-PpersonalSports=true` verilir; `scripts/user-test-build.ps1` bunu kendisi ayarlar, herkese açık derlemede bayrak yoktur. Bu kurulumda futbol ve NBA için ilk kaynak ESPN’dir. Üyelik, anahtar ve kulüp logosu gerekmez. Takım seçilmez, kayıtlı tercihler korunur. Voleybol ve diğer basketbol ligleri için doğrulanmamış bir adres atanmaz.

Genel dağıtımda seçenek verilmez. Varsayılan değer kapalıdır. Yedekten gelen kişisel ayarlar bu kararı değiştirmez. ESPN’in site uçları resmî bir geliştirici sözleşmesi sunmaz. ADR-0067 ve üçüncü taraf denetimindeki kullanım koşulu riski sürer. Herkese açık APK bu yolu açık sunmamalıdır.

Anlık skor, puan durumu, takımlar ve maç özeti aynı `SportsSource` sözleşmesini kullanır. Spor ayarları ve mevcut `sports_set` aracı lig başına kaynağı ve adresin lig kodunu, ayrıca ortak canlı yenileme süresini değiştirir. Ana makine sabittir. Araç serbest URL, başlık ya da anahtar alamaz. `sports_settings` durumu ve okunamayan ligleri gösterir. Son kaynak değişikliği ayarlardan veya `undo_feed` ile geri alınabilir. Ajan, kullanıcının izlediği lig ve takımları esas alır. Kaynak değişikliği ve ilk okuma hatası için bildirim ve proaktif kart kullanılır.

Bağlı servis seçimi mevcut kasa tanımını kullanır. Yeni bir bağlantı kurmaz. ESPN okuması başarısız olduğunda ücretli bir servise geçilmez. Zorunlu maç bilgisi eksikse yanıt reddedilir. Başarılı son okuma bellekte kaldığı sürece saatiyle gösterilir. Boş maç dizisi geçerli bir gündür. Yeniden başlatma önbelleği temizler.

## Denetim

Sahte saat ve yerel yanıtlarla canlı önbellek, tek tablolu lig, kadro için ayrı istek aralığı, skor ve olay sırası, kaynak seçimi, geri alma ve bozuk yanıt sınanır. Cihazda kişisel ve genel derlemeyi ayrı kontrol et. Canlı maçı aç, bağlantıyı kes, son güncelleme saatine bak. Kaynağı değiştir, bildirimi aç ve geri al. Sessiz saatleri ve ekran kapalıyken yenilemeyi dene.
