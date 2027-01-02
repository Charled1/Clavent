# ADR-0132: Sayfası olmayan alanların iş kartı ve alanlar arasında yalnız uygunluk

Tarih: 2027-01-02 · Durum: kabul edildi.

## Bağlam
#50'nin 6. bölümü her alan için istek, sonuç kartı, izin reddi ve hata yolu istiyor. Araştırma, seyahat, posta, belge ve kod
gibi alanların kartı yoktu. `calendar_add` aynı etkinliği iki kez yazabiliyor, dolu saati söylemiyordu. Listeler ajana kapalıydı.

## Karar
1. **İş kartı turun kendi adımlarından sayılır:** açılan siteler, dosya adları, okunan mesaj sayısı, tamamlanmayan adım.
   Modelin sözünden rakam alınmaz; mesajın içeriği ve tam adres karta girmez. Dokununca Kayıt, Hafıza ya da öneri sayfası açılır.
2. **Takvim çift yazmaz.** Aynı ad ve başlangıç varsa `calendar_add` hiçbir şey eklemez. Saat doluysa yazmadan döner;
   yalnız `if_busy=add` ile, yani kullanıcı kabul edince eklenir. Tüm gün, boş işaretli ve reddedilmiş etkinlikler saat kaplamaz.
3. **Başka alan yalnız uygunluğu görür.** `calendar_free` dolu saatleri söyler; ad, yer ve kişi söylemez. Spor ajanı bunu kullanır.
4. **Listeler:** `list_find` okur, `list_save` yazar. Değişiklik okunan sürümü ister, eski sürümler kalır, silme aracı yoktur.

## Sonuçlar
- `ModuleScenariosTest` gerçek Blood beynini, izin kapısını ve kart kodunu çalıştırır. Model yanıtları ve alan araçları sahtedir:
  modelin Türkçe istekten doğru aracı seçtiğini göstermez; o, gerçek modelle denenir.
- Takvim izni yoksa çakışma bilinemez ve `calendar_free` bunu "boş" diye söylemez.
