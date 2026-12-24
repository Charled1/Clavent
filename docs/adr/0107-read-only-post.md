# ADR-0107: Kasada soru soran POST ve fon geçmişi aracı

Tarih: 2026-12-23 · Durum: kabul edildi (kullanıcı ekran görüntüsüyle bildirdi) · ADR-0067 ve ADR-0076'yı genişletir

## Bağlam

Ajan bir fonun fiyat geçmişini istedi. Doğru adresi buldu, ama veri yalnız POST gövdesiyle geliyordu ve kasa yalnız GET
tanıyordu. Sonunda kalıcı bir yol kuramadı, telefona bir betik yazdı. Oysa uygulama aynı fiyatları kendi hesabı için zaten
okuyordu (ADR-0036); ajana bunun aracı verilmemişti.

## Karar

1. **`fund_prices` (READ, kartsız).** TEFAS fonunun son 1, 3, 6, 12, 36 ya da 60 aylık fiyatları, dönemdeki değişim ve yıla
   vurulmuş hali. Uzun dönem hafta ya da ay sonlarına seyreltilir. Aynı soru yarım saat içinde yeniden gönderilmez.
2. **Kasada POST ucu.** `method: POST`, `body: [adlar]`, `bodyAs: json | form`. `api_call` READ kalır, çünkü:
   - yalnız **anahtarsız** serviste olur: anahtarla giden bir POST kullanıcı adına iş yapabilir;
   - yol, sorgu ve gövdedeki her değerin sınırlı bir tanımı vardır (`enum`, `integer`, `date`, desenli `string`); serbest metin yoktur;
   - 64 karakterden uzun gövde değeri, deseni ne derse desin, dışa gönderim gibi sorulur;
   - servis yine kullanıcının onayıyla açılır, onay formu ucun yanında POST yazar.
   Tek değerli alanı (`"dil":"TR"`) uygulama kendisi doldurur.

Öteki kurallar aynen durur: https ve 443, genel adres, yönlendirme yok, günlük tavan, en kısa aralık, `<untrusted>`.

## Sonuçlar

- `api_write` (ADR-0067 §6) hâlâ yok; veri değiştiren uçlar kasaya giremez. Uygulama bir POST ucunun gerçekten yalnız okuduğunu
  bilemez; bunu kullanıcının onayı ve sınırlı gövde karşılar.
- Site API (ADR-0102) POST'u hâlâ görmez. TEFAS'ta görse de okumazdı: sitenin `robots.txt` dosyası `/api/` yolunu
  otomatik okuyucuya kapatıyor ve Site API bu dosyaya uyar. `fund_prices` ve fon fiyatı, ADR-0036'daki kişisel ve seyrek
  kullanım kararına dayanır; herkese açık sürümden önce bu kaynağa yeniden bakılmalı.
