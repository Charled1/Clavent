# ADR-0126: Yeni sürümü kendiliğinden fark etme

Durum: kabul (kullanıcı 2026-12-26: "otomatik güncelleme ekleyelim, parametrik olsun"). ADR-0077'nin "yalnız elle denetim" kuralını değiştirir.

## Karar
1. Hakkında'da üç seçenek: **Hiçbir şey yapma**, **Haber ver** (varsayılan), **İndir ve haber ver**.
2. Uygulama ayaktayken 12 saatte bir, yalnız 09:00–22:00 arasında GitHub'ın son sürüm adresine bakılır; hata olursa üç saat
   sonra yeniden. Alarm kurulmaz, telefon bunun için uyandırılmaz. İstekte kullanıcıya ait bilgi yoktur.
3. İndirme yalnız ölçülü olmayan ağda kendiliğinden başlar (dosya 100 MB'tan büyük). ADR-0077 §3'ün dört denetimi aynen geçer;
   geçmeyen dosya silinir ve bildirilmez. Artık gerekmeyen dosyalar silinir.
4. Her sürüm bir kez, sessiz bildirilir. Bildirim Hakkında'yı açar, kendisi kurmaz.
5. **Kurulum kullanıcınındır** (ADR-0077 §4 değişmez). Tamamen sessiz kurulum bilerek yok: hedef API 28 olduğu için Android buna
   izin vermez; Shizuku ile yapılabilirdi, ama o zaman GitHub hesabını ele geçiren biri geniş izinli bir uygulamayı herkesin
   telefonuna kimse dokunmadan kurabilirdi. Son dokunuş bu yolu keser, ayrıca kurulum süren bir işi kesmez.
