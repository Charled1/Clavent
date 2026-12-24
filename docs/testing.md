# Cihaz testi ve hata toplama (sürüm 0.3.0)

Her hata için **Teşhis → Raporu kopyala** ile raporu al ve aşağıdaki şablonla tek başlık altında topla.

```
### [kısa başlık]
- Senaryo: (aşağıdaki listeden numara)
- Ne bekledim:
- Ne oldu:
- Ekran görüntüsü: (varsa)
- Teşhis raporu:
  <yapıştır>
```

## İlk açılışta bir kez
1. **Ayarlar → Telefon izinleri:** hepsi ✓ olsun (ekran kontrolü, bildirim erişimi, diğer uygulamaların üstünde, bildirimler).
2. **Ayarlar → Arka planda çalışma:** pil optimizasyonu muaf; Otomatik başlatma açık; HyperOS'ta "Kısıtlama yok"; son uygulamalarda kilit.
3. Shizuku'yu başlat → **Shizuku'da izin ver** → **Arka plan ayarlarını uygula** (çıktıda OK satırları).
4. **Açma yolları:** balonu aç; bildirim çekmecesine Claude kutucuğunu ekle.

## Senaryolar
| # | Ne dene | Beklenen |
|---|---|---|
| 1 | Sohbet: "Hesap makinesini aç, 12×7 hesapla" | Mavi çerçeve yanar, balonda "Dokunuyor…", sonuç 84 |
| 2 | "WhatsApp'ta kendime 'test' yaz ve gönder" | Gönder'e basmadan önce onay bildirimi; Reddet → Claude durur |
| 3 | Otomatik onay 30 dk → 1'i (hesap makinesi) tekrarla + basit bir dosya düzenlet | Hesap makinesi ve dosya işi sormadan yapılır; 2'deki mesaj gönderimi yine onay bildirimi ister |
| 4 | Biri sana WhatsApp'tan yazsın → "Ahmet'le sohbeti bağlama göre sürdür" | notif_wait → notif_reply döngüsü; "dur" deyince durur |
| 5 | Sohbette 🖼 ile resim ekle → "bu ne?" | Claude resmi görür |
| 6 | 📎 ile PDF ekle → "özetle" | `~/uploads/…` yolundan okur |
| 7 | 🎤 ile sor | Sesli yanıt (Ayarlar → Yanıtları sesli oku) |
| 8 | Balona dokun (başka uygulamadayken) → "bu ekranı özetle" | Bağlam: o uygulama; sheet kapanır, yanıt bildirim olarak gelir |
| 9 | Balona basılı tut | Doğrudan sesli giriş |
| 10 | Bir uygulamada metin seç → Claude | Hızlı sohbet seçili metinle açılır |
| 11 | Dosya/resim paylaş → Claude | Ek olarak gelir |
| 12 | ☰ → eski sohbet seç → devam et | Eski mesajlar görünür, Claude bağlamı hatırlar |
| 13 | `/` yaz | Skill/komut listesi; `/mcp`, `/mcp-ekle`, `/skill-yukle` çalışır |
| 14 | Model/Efor çipini değiştir → mesaj | Yeni modelle yanıt (Teşhis logunda `model=`) |
| 15 | "Android shell ile pil durumunu göster" | Onay → `dumpsys battery` çıktısı |
| 16 | Ayarlar → Yetenekler → Ekran kontrolünü kapat → 1'i dene | Claude kapalı olduğunu söyler |
| 17 | Banka uygulamasını aç → "buraya dokun" | Reddedilir, sana devreder |
| 18 | Ekranı kapat, uzun bir iş ver (ör. 20 dk her dakika dosyaya saat yaz) | Kesintisiz biter |

## Olası sorunlu noktalar
| Belirti | Bak |
|---|---|
| Sohbet "Claude Code kapandı" | Teşhis → `chat/stderr` satırları |
| Onay gelmiyor | Bildirim izni; "Onaylar" kanalı sessize alınmış mı |
| Balon görünmüyor | "Diğer uygulamaların üstünde" izni; Ayarlar'da balon anahtarı |
| Ekran araçları "service is off" | HyperOS erişilebilirliği kapatmış olabilir → yeniden aç |
| Shizuku "not running" | Yeniden başlatmadan sonra Shizuku'yu tekrar başlat |
