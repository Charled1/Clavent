# ADR-0114: Resim ve video adresleri veridir, ajan yenisini öğrenir

Durum: Kabul · 24 Aralık 2026 (kullanıcı kararı)

## Bağlam

Sohbet modelleri iki üç ortak kalıpla konuşur; resim ve video üretenler konuşmaz. NVIDIA resmi ayrı bir sunucuda
üretir, OpenCode Zen'de her model ailesinin yolu farklıdır, Google anahtarı başka başlıkta ister, videoların çoğu
dosya yerine bir iş numarası döner. Uygulama ise her sağlayıcıda aynı iki yolu deniyordu. Sonuç: hangi modelin resim
ürettiği listede ayrılmıyor, seçilen model de çoğu sağlayıcıda resim vermiyordu.

## Karar

1. **Adres veridir.** `MediaEnd`: sağlayıcı, tür (resim/video), modeller, adres, gövde, dosyanın cevaptaki yeri,
   anahtarın başlığı, varsa iş sorma adresi. Bilinenler `MediaEndsKnown` içinde uygulamayla gelir.
2. **Ajan öğrenir.** Adres bilinmiyorsa ya da değiştiyse ajan sağlayıcının kendi sayfasını okur ve `media_end_save`
   çağırır. Araç adresi gerçek bir istekle dener; resim gelmezse (video işi başlamazsa) hiçbir şey saklamaz.
   Öğrenilen adres, uygulamayla gelenin önüne geçer. `media_end_list` ne bilindiğini söyler, `media_end_remove` siler.
3. **Anahtar evinden çıkmaz.** Adresler https olmalı ve sağlayıcının kendi alan adında durmalı (`mediaEndProblem`).
   Paylaşılan alan adlarında (googleapis.com, workers.dev, com.tr…) yalnız aynı sunucu sayılır. Yönlendirme izlenmez;
   dosya başka bir yerdeyse anahtarsız indirilir. Anahtar gövdeye yazılamaz, saklanan kayda ve araç cevabına girmez.
4. **Modeller ayrılır.** Sağlayıcının `type` / `output_modalities` bilgisi önce, bilinen aile adları sonra gelir.
   Yazı yazan bir model resim ya da video için önerilmez. Video ayrı bir iş oldu (`Capability.VIDEO`).

## Sonuçlar

- Yeni sağlayıcı ya da değişen adres için uygulama güncellemesi gerekmez.
- Deneme gerçek bir üretimdir, sağlayıcı ücret alabilir; bu yüzden kullanıcının istediği resim doğrudan deneme
  olarak kullanılabilir (`test_prompt`) ve günlük sınır burada da sayılır.
- Video işleri uygulama kapanınca unutulur (ADR-0056'daki gibi).
- Araçlar `PolicyEngine`'den geçer; `PhoneTool` arayüzü değişmedi, yeni bağımlılık yok.
