# ADR-0137: PC sürümü Blood ile yazılır

Tarih: 2027-01-02 · Durum: kabul (proje sahibi, 2 Ocak 2027: "PC versiyonu Blood olsun"). ADR-0135'in dil ve modül kısmını değiştirir; kuralları aynen sürer.

## Bağlam
Plan, PC'yi Kotlin ve Compose Desktop ile yazıyordu. Telefonun ağır hesabı ve oyunları zaten Blood. Karardan önce Windows'ta denendi:
`pkg/ui` ile pencere 451 ms'de açıldı, kurulu Codex ve Claude Code ile konuşuldu, süreç ağacı Windows'un iş nesnesiyle kapandı.

## Karar
1. PC'nin tamamı `pc/` altında Blood paketleridir: önce `guests` (ajan bağlantıları ve izin kapısı), sonra pencere. Compose Desktop kullanılmaz.
2. Telefon uygulaması ve telefonun motoru Kotlin kalır. PC onlara bağlanmaz; ortak olan kurallar ve davranış testleridir.
3. **Konuşma saf bir durum makinesidir** (`Talk`): satır girer, olay ve satır çıkar. Süreci yalnız `Job` bilir. Kapının saati dışarıdan verilir, kendi başına iş başlatmaz.
4. Claude Code'un izin soruları aynı satırlardan gelir (`--permission-prompt-tool stdio`). Yerel sunucu, kapı numarası ve oturum anahtarı gerekmez. Bu biçim
   Anthropic'in belgesinde yok; 2.1.358 ile denendi. Değişirse soru cevapsız kalır ve program işi reddeder, izin sayılmaz.
5. Sürüm 0.0.24'e sabittir. Windows'ta Visual Studio istenmez: Clang Android NDK'dan, kitaplıklar MinGW'den gelir (`pc/windows/link.sh`, blood-port'tan).

## Sonuçlar
- Blood henüz deneme sürümü, Windows paketi "deneysel" işaretli. Dil değişince `pc/` de değişir; sürüm yükseltmek ayrı iştir.
- Blood'un TLS'i bağımsız denetimden geçmedi. CLI ajanlarını etkilemez, çünkü ağa onlar çıkar. Anahtarla çalışan sağlayıcılar (12. adım) için ayrıca karar gerekir.
- Kotlin'deki ilk üç adımın davranış testleri Blood'a taşındı, Kotlin kodu birleştirilmez.
- `pc/` testleri Linux'ta CI'da, Windows'ta geliştiricinin bilgisayarında koşar.
