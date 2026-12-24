# ADR-0108: Yapılamayan işler Eksik defterine yazılır

Durum: Kabul (2026-12-23). Maket: `docs/design/leap/maketler-9-eksikler.html`, öneri: `docs/design/leap/eksikler-oneri.md` 1. madde.
ADR-0083 (dersler) ve ADR-0084 (iş kaydı) üzerine kurulur; `PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez.

## Bağlam
Ajanın bitiremediği iş sohbetle birlikte unutuluyordu. `task_abort` gerekçesi yalnız ajana 30 gün not olarak dönüyor; kullanıcı
neyin eksik olduğunu, ne kadar sık istendiğini ve onu kimin kapatabileceğini hiçbir yerde görmüyordu.

## Karar
- **Kaynak `task_abort`'tur.** Araca isteğe bağlı `gap` alanı eklendi: işin türü (`work`), kimin kapatacağı (`needs`), ne eksik
  (`missing`), denenen yollar (`tried`) ve izin gerekiyorsa hangisi (`grant`, kapalı liste). Ek model çağrısı yoktur.

| `needs` | Kim kapatır |
|---|---|
| `tool` | Var olan araçlarla küçük bir alet (alet yazma ayrı ADR; o güne kadar güncelleme listesinde durur) |
| `app` | Uygulamaya yeni bir parça, yani güncelleme |
| `user` | Kullanıcının vereceği izin ya da giriş |
| `never` | Hiç kimse; ajan bunu yapmaz |

- **Ret eksik değildir.** İçinde ret (politika, hardline, kullanıcının "hayır"ı) olan turdan `tool` ve `app` yazılmaz.
- **İsteğin sözleri saklanmaz.** Yalnız tek yönlü konu izleri durur (`topicOf`). Ajanın cümlelerinden adres, bağlantı, dosya yolu ve
  uzun sayılar silinir. Adı yalnız dış metinde geçen kelimelerden oluşan satır yazılmaz.
- **Aynı iş tek satırdır.** Ad ya da istek konusu benzerse eski satıra bir gün eklenir; bir saat içindeki yineleme sayılmaz.
- **Kapanış ölçüyle olur.** Aynı konudaki iş açık kalan bir şey olmadan biterse (`performance.js` sonucu `ok`) satıra "oldu" yazılır.
  Tek sefer "geçen sefer oldu" diye görünür, art arda ikincisinde "artık yapıyorum" olur; sonraki başarısızlık satırı yeniden açar.
- **Dosyaların tek yazarı vardır** (`book.js`, `EngineBook`): `dsh-home/android/gaps.json` motorun, `gaps-control.json` uygulamanındır.
  Ajanın dosya ve kabuk araçları ikisine de yazamaz (`EngineFilesGuard`). Ajan defteri `gap_list` ile okur, `gap_forget` ile
  kullanıcı isteyince bir satırı siler.
- **Kullanıcı görür ve yönetir.** Ayarlar → Düşünme → Eksik defteri; Hafıza sayfasında satırı, cevabın altında "Deftere bak" notu
  vardır. Aç/kapat, tek satır sil, hepsini boşalt. "Hepsini unut" defteri de boşaltır.
- **Güncelleme listesi kendiliğinden gönderilmez.** Kullanıcı ekranda gördüğü metni kendisi paylaşır ya da kopyalar.

## Sınırlar
- `task_abort` çağırmadan yalnız "yapamıyorum" diyen cevap yakalanmaz. Sistem istemi bu durumda aracı kullanmasını söyler.
- Defter şifreli değildir; uygulamanın özel klasöründe, derslerle aynı yerdedir. İçinde istek metni olmadığı için yeterli görüldü.
- Yedeğe girmez (dersler gibi): satırlar bu telefondaki izin ve sürüme bağlıdır.
- Kişi adlarını kod ayıklayamaz. Ajana yazmaması söylenir, paylaşma ekranı da önce okumasını hatırlatır.
- Güncelleme listesini okuyan ajan (bilgisayardaki) onu veri saymalıdır; satırlar bir sayfadan etkilenmiş olabilir.
