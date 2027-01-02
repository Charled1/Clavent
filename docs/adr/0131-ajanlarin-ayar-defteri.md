# ADR-0131: Teknik ayarları alanın ajanı yönetir, kullanıcının sözü üstündür

Tarih: 2027-01-02 · Durum: kabul edildi. ADR-0079'un yolunu bütün alanlara taşır; Vadeli kendi geçmişini korur.

## Bağlam
#50 teknik ayarları ajana bırakıyor. Vadeli dışında bir değişikliğin eskisi, nedeni ve geri dönüşü tutulmuyordu;
`/agent` kilidi yalnız ajan kartını koruyordu, alanın ayarlarını korumuyordu.

## Karar
1. **Tek yol `SettingBook`'tur.** Ajanın değiştirebildiği her ayar `AreaSettings.kt` içinde sahibi, geçerli değerleri ve sınır
   yönüyle yazılıdır. Orada olmayan ayar ajana kapalıdır. Kimin neyi değiştirdiği `docs/ayar-sahipligi.md` tablosundadır.
2. **Kayıt önce yazılır.** Eski ve yeni değer, neden, süre, ajan ve sonuç tutulur. Değer yazıldıktan sonra geri okunur; tutmadıysa
   eskisi döner. Süreç arada ölürse açılışta eskisi döner.
3. **Azı serbest, fazlası kullanıcının.** Para ya da uyanma getiren ayarlarda ajan kullanıcının seçtiğinin altına inebilir;
   üstü için yalnız kullanıcının yanıtlayabildiği kart çıkar. Tam onay bu kartı yanıtlamaz.
4. **Kilit herkesten üstündür.** Ajanın tamamı ya da tek ayar kilitlenir, yeniden başlatmada kalır, "kullanıcı istedi" sözüyle
   de aşılmaz. Kilidi araç açamaz: tek ayar kullanıcının kartıyla, ajanın tamamı ekrandan ya da `/agent … aç` ile açılır.
5. **Geri alınan değer 14 gün dönmez**, kullanıcı istemedikçe. Değer o arada elle değiştiyse geri alma üstüne yazmaz.
6. **Eski araçlar da aynı kurala bağlıdır.** `proactive_settings` ve `sports_set` `BookedTool` ile sarılır. Vadeli'nin
   `AgentRules` yolu risk ajanının kilidine bakar.
7. Kayıt okunamıyorsa kilitler de bilinmez: ajan hiçbir ayarı değiştiremez.

## Sonuçlar
- "Neden böyle ayarladın", "eski haline dön", "bunu değiştirme" ve "duraklat" sohbette doğal dille (`crew_settings`,
  `crew_control`), `/agent` ile ve ajan kartında çalışır.
- Yardımcı ajanlar bu araçları tutamaz; değişikliği ana ajan, ayarın sahibi adına yapar.
- Geri okuma değerin yazıldığını gösterir, işe yaradığını göstermez.
