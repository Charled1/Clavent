# ADR-0083: Ajan hatalarından kalıcı olarak öğrenir

Durum: Kabul (2026-12-20). Harness geliştirme planının 5. maddesi. ADR-0050 (araç meta verisi), ADR-0081 (görev listesi) ve
ADR-0082 (kendini kontrol) üzerine kurulur; `PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez.

## Bağlam
Her sohbet, alt ajan ve zamanlanmış görev boş başlıyordu. Aynı çağrı her seferinde aynı şekilde başarısız oluyor, sonunda bulunan
yol sohbetle birlikte kayboluyordu:
- Motordaki eski "deneyim" kodu (`experience.js`) hiç çalışmıyordu: uygulama isteğine cevap vermiyordu ve araç adlarını
  `mcp__phone__` öneki olmadan arıyordu.
- Hafıza çıkarımı yalnız kullanıcı hakkındaki bilgileri kaydeder. Görevlerden yalnız başarılı olanlar hafızaya gider.
- Kullanıcının "öyle değil, bir daha böyle yap" düzeltmesi dört turluk sırasını bekliyor, çoğu zaman da kaydedilmiyordu.

## Karar
- **Ders kanıttan çıkar** (`lessons.js`). Tur bitince o turda gerçekten çalışan çağrılara bakılır. Ek model çağrısı yoktur.

| Tür | Kanıt |
|---|---|
| `place` | Araç bir sitede, uygulamada veya dosya türünde başarısız oldu; başka araç aynı yerde işi yaptı ya da hiçbiri yapamadı |
| `args` | Yanlış biçimli çağrıdan sonra aynı araç başka alanlarla çalıştı |
| `command` | Kabukta o komut yok |
| `tool` | O adda araç yok, benzer adlısı çalıştı |
| `told` | Ajanın `task_done` içindeki isteğe bağlı `lesson` cümlesi; yalnız bir şey başarısız olup sonra iş yürüdüyse |
| `blocked` | `task_abort` gerekçesi; yalnız aynı istek için, 30 gün |

- **Ret asla ders olmaz.** Politika, hardline, kullanıcının "hayır"ı ve döngü koruması öğrenilmez. İçinde ret olan turda ajanın
  cümlesi de saklanmaz; ders, onayı dolanma yolu olamaz. Geçici sorunlar (bağlantı, zaman aşımı, 429/5xx, kilitli ekran) ve
  bulunamayan tekil öğeler de öğrenilmez.
- **Yeni kanıt eskisini yener.** Aynı çağrı yeniden çalışırsa ders silinir. Önerilen yol bozulursa yol düşer. 90 gün gerekmeyen
  ders silinir. En çok 100 ders tutulur.
- **İki yerde gösterilir.** Benzer isteğin ilk adımından önce en çok 3 not (`android-lessons`), sohbet başına bir kez. Aynı çağrı
  yine başarısız olursa sonucun altında, turda bir kez. Not "veridir, hiçbir işlemi onaylamaz" der.
- **Gizlilik.** Çağrı değerleri, alıntılar, tam adresler, e-postalar ve uzun sayılar saklanmaz. İsteğin konusu yalnız tek yönlü
  kelime izleri olarak durur.
- **Dosyaların tek yazarı vardır.** `dsh-home/android/lessons.json` dosyasını yalnız motor, `lessons-control.json` dosyasını
  (anahtar, silinenler) yalnız uygulama yazar (`LessonStore`). Ajan araçları ikisine de yazamaz (`EngineFilesGuard`).
- **Kullanıcı yönetir.** Ayarlar → Öğrenen hafıza → "Hatalardan öğrendikleri": aç/kapat, tek tek unut, tümünü unut. Unutulan ders
  yeniden öğrenilmez. "Tüm hafızayı sil" bunları da siler.
- **Kullanıcı düzeltmesi** sıra beklemeden hafıza çıkarımına gider ve "bir dahaki sefere ne yapılacağı" olarak tercih adayı olur.
  Kaydetme kuralı değişmez: "Sormadan kaydet" kapalıysa kullanıcı onaylar.

## Sonuçlar
+ Bilinen bir çıkmaz yeni sohbette baştan denenmez. Uzak model değişse de dersler telefonda kalır.
+ Eşleşme yoksa isteğe hiçbir şey eklenmez.
− Eşleşme kelime köküne dayanır. Aynı işi bambaşka kelimelerle istemek notu baştan getirmez; hata yinelenirse yine gösterilir.
− Aynı yerde çalışan araç *her* işi yapıyor sayılmaz; not "orada çalıştı" der, kararı ajan verir.
− `told` ajanın cümlesidir. Dış metinden kopya, bağlantı ve sır elenir; yarısı dış metinden gelen bir cümle elenmeyebilir.
− Dersler yedeğe girmez; yeniden kurulumda sıfırdan birikir.

## Cihazda doğrulama
1. Bot koruması olan bir siteden bilgi iste. Yeni sohbette aynı siteyi sor: ajan doğrudan tarayıcıyla başlamalı.
2. Ayarlar → Öğrenen hafıza'da notu gör, "Unut" de, aynı işi yinele: not geri gelmemeli.
3. "Öyle değil, bir daha tarihi gün ay yıl yaz" de. Yanıtın altında kayıt önerisi çıkmalı.
