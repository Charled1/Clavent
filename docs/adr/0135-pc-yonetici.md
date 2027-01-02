# ADR-0135: PC sürümü kurulu ajanları yönetir

Tarih: 2027-01-02 · Durum: öneri. Birleştirilirse kabul edilmiş sayılır. Yapım planı: [PLAN-PC.md](../../PLAN-PC.md).

## Bağlam
PC'de kullanıcı Claude Code, Codex ve başka ajanları aynı anda, kendi botlarıyla birlikte kullanmak istiyor. Abonelikler bu
programların kendi girişine bağlı; girişlerini bizim motorumuza taşımak Anthropic ve Google'da yasak. `:engine` bugün Android
kitaplığı olarak derleniyor ve `:chat`, `:memory`, `:budget` modüllerini de getiriyor.

## Karar
1. **Kendi CLI'ı olan her ajan aynı yoldan bağlanır** (proje sahibi, 2 Ocak 2027). Clavent kullanıcının kurduğu programı değiştirmeden alt
   süreç olarak çalıştırır. Girişi o program yapar; Clavent giriş bilgisi istemez, okumaz, saklamaz. Adres ve anahtar yolu yalnız
   CLI'ı olmayan sağlayıcılar ve yerel modeller içindir.
2. **Tek sözleşme, program başına küçük bir bağlayıcı.** Claude Code `claude -p` ve JSON satırlarıyla, Codex `codex app-server`
   ile, ötekiler ACP ile bağlanır. Bağlayıcılar yeni `:guests` modülündedir, Android bilmez.
3. **Yardımcı işi Clavent dağıtır.** İş önce kullanıcının kurduğu ajanlara gider. Sıra modele rica edilmez, kodda uygulanır.
4. **Yazan her ajan ayrı kopyada çalışır.** Ana koda almak ve uzak depoya göndermek ayrı ayrı onaylanır.
5. **Bütün izin soruları tek kapıdan geçer.** Cevapsız soru "hayır"dır.
6. **Yaşam alanları telefonda kalır.** PC'de yalnız ajanlar ve işler vardır. Telefondan hiçbir özellik çıkmaz.
7. **Kendi botlarımız `:brain` üzerinde çalışır.** `:brain`, botlara sıra gelince düz JVM modülü olur.

## Seçilmeyenler
- **T3 Code'u çatallamak:** lisansı uygun, ama kendi motoru var ve yalnız sunucusu yaklaşık 465 bin satır TypeScript. Clavent onun kabuğu olurdu.
- **Claude Agent SDK paketi:** başkalarına verilen ürünlerde API anahtarı istiyor.
- **Önce `:engine` modülünü bölmek:** ilk kullanılır sürümü geciktirir, telefonu riske atar.

## Sonuçlar
- Programların komutları ve izinleri değişebilir. Bağlayıcı testleri sahte programla koşar, gerçek programla deneme elle yapılır.
- Her programın izin kipi farklıdır; Clavent yalnız kendisine sorulanı yönetir ve bunu ekranda söyler.
- PC kapalıyken bot çalışmaz.
- Herkese dağıtmadan önce Anthropic'in ticari şartları ve `claude -p` ile abonelik kullanımı netleşmelidir. Karar proje sahibinindir.
