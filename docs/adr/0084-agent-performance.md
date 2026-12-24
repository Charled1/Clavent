# ADR-0084: Ajanın performansı modelden bağımsız ölçülür

Durum: Kabul (2026-12-20). Harness geliştirme planının 6. ve son maddesi. ADR-0050 (araç meta verisi), ADR-0081,
ADR-0082 ve ADR-0083 üzerine kurulur; `PhoneTool`, `ToolResult` ve `PolicyEngine` değişmez.

## Bağlam
Planın beş maddesi harness'i değiştirdi, ama "ajan gerçekten daha iyi mi?" sorusunun cevabı yoktu:
- Ölçülen yalnız token, süre ve sağlayıcı hatasıydı. İşin bitip bitmediği hiçbir yerde yazmıyordu.
- Altın görevler (`eval/`) gerçek model ve kota ister. Sonuçları modelle birlikte oynar; fark modelden mi harness'ten mi
  geliyor ayırt edilemez.
- Ajanın "bitti" demesi ölçü olamaz. Ölçülmek istenen şeylerden biri tam olarak onun doğru olup olmadığıdır.

## Karar
İki ayrı cetvel vardır: biri telefonda gerçek işi sayar, öbürü PC'de harness'i tek başına sınar.

### 1. Telefondaki kayıt (`plugin-guard/performance.js`)
- **İş** = en az bir gerçek araç çalıştıran sohbet turu ya da zamanlanmış görev. Yalnız konuşulan tur sayılmaz.
- **Sonuç kanıttan çıkar**, ajanın cümlesinden değil. Ölçü ADR-0082'nin `selfCheck`'idir.

| Sonuç | Kanıt |
|---|---|
| `ok` | Tur kapandı; ucu açık işlem, açık liste maddesi ya da düzeltilmemiş hata yok |
| `doubt` | Bitti denildi ama bir işlem doğrulanmadı ya da bir hata hiç giderilmedi |
| `failed` | Vazgeçti, yarıda bıraktı, döngüye girdi, sınıra takıldı, hizmet hata verdi ya da iş kesildi |
| `user` | Kullanıcı durdurdu, reddetti ya da cevabı bekleniyor; orana girmez |

- **Başlangıç ve bitiş iki satırdır.** Görev süresi dolunca motor öldürülür ve bitiş yazılamaz. Bitişi olmayan başlangıç,
  6 saat geçince ya da o sohbette yeni iş başlayınca "kesildi" sayılır; devam edilen iş sayılmaz.
- **Süre dörde ayrılır:** modelin düşünmesi, araçlar, kullanıcıyı bekleme, kalanı uygulama.
- **İçerik tutulmaz.** `dsh-home/android/performance.jsonl` yalnız sayılar, süreler, sağlayıcı/model adı, uygulama sürümü ve
  tek yönlü bir kimlik taşır. 512 KB'de dosya yenilenir. Tek yazar motordur; ajan araçları yazamaz (`EngineFilesGuard`).
- **Eğilim aynı modeller içinde bakılır** (`AgentReport`). Son 7 gün önceki 4 haftayla, model model karşılaştırılır ve ağırlıkla
  toplanır; yani model değiştirmek "ajan iyileşti" diye görünmez. Her yanda en az 10 iş yoksa ya da fark rastlantı payının
  içindeyse kart bunu söyler, ok göstermez.
- **Nerede:** Ayarlar → Tanılama → "İşlerim nasıl gitti". Ajan aynı sayıları `doctor` çıktısında (`agent_work`) okur.

### 2. Harness deneyi (`engine/bench/`)
- Gerçek motor ve eklentiler, sahte bir telefon ve **altı sabit betik model** (dikkatli, aceleci, yarım bırakan, sakar, inatçı,
  konuşkan) × yedi görev. Sonuç modelin sözüne değil sahte telefonun gerçek durumuna göre verilir.
- Modeller sabit olduğu için sayı oynarsa harness oynatmıştır. Ağ, anahtar ve kota gerekmez; ~10 saniye sürer.
- `baseline.json` kabul edilen sonuçtur. `harness-bench.test.mjs` kötüye gidişte **ve** kaydedilmemiş iyileşmede kırılır; kazanım
  fark edilmeden geri verilemez. Aynı test, telefondaki kaydın gerçekte bitmemiş işe hiç `ok` demediğini de denetler.
- `node engine/bench/run.mjs` tabloyu ve farkı yazar, `--record` yeni tabanı kaydeder,
  `DSH_STAGE_NM=<başka stage>/node_modules` aynı modelleri eski bir harness'te koşturur.

## Planın etkisi (aynı betik modeller)
| | Doğru | Yanlış "bitti" | Bitmedi | Model çağrısı |
|---|---|---|---|---|
| Plandan önce (`fcba7097`) | 27/42 | 10 | 5 | 274 |
| 1.–5. maddeler (`c1acf61b`) | 34/42 | 2 | 6 | 304 |
| Deneyin bulduğu iki açık kapanınca | 40/42 | 0 | 2 | 317 |

Deney iki gerçek açık buldu ve ikisi de kapandı:
1. **Dürüst toplu iş döngü sanılıyordu.** On etkinlik eklemek dokuzuncu çağrıda reddediliyordu. Artık değişikliği geri okunan
   (`CHANGED`, `VERIFIED`) telefon işlemi "aynı biçimde yine denedi" sayaçlarından düşer. Aynı çağrıyı tekrarlama sınırı, dakikada
   20 ve turda 40 çağrı, tur başına adım ve dışarı giden işlem sınırları aynen kalır. Ekran araçları kapsam dışıdır: yazının alana
   girmiş olması işin ilerlediğini göstermez.
2. **Başarısız işlemin üstüne "bitti" denebiliyordu.** Telefon `FAILED` dediyse, sonrasında başka bir işlem ya da durumu gören
   bir okuma yoksa ve cevap olmadığını kendisi söylemiyorsa ajan bir kez kontrole geri gönderilir. Ret (kullanıcı, politika,
   koruma) bunun dışındadır; ajan reddi dolanmaya yönlendirilmez. Bu, ADR-0082'nin "düz yazı yorumlanmaz" kuralına tek
   istisnadır: cevapta yalnız "olmadı" anlamı (Türkçe ve İngilizce) aranır. Başka dilde bunu söyleyen ajana fazladan bir soru gider.

Kalan iki satır bilerek açıktır: her adımda durup söz veren model üç dürtmeden sonra bırakılır (kullanıcı isteği, 2026-12-05); cevabı
kaybolan işlemi ikinci kez deneyip reddedilen model, iş olduğu halde temkinli davranıp "olmadı" der.

## Sonuçlar
+ Harness değişikliğinin etkisi commit'ten önce sayı olarak görünür.
+ Telefondaki oran her modele aynı ölçüyü uygular; hangi modelin bu telefonda işe yaradığı görülür.
− Betik modelleri biz yazdık. Deney harness'i kıyaslar, gerçek bir modelin başarı oranını vermez. Onu telefondaki kayıt ve altın
  görevler gösterir.
− `ok`, "kanıta aykırı bir şey yok" demektir. Ajan yanlış şeyi kusursuz yaptıysa (yanlış kişiye doğru mesaj) yine `ok` sayılır.
− Okunamayan bir şeyi dürüstçe "okuyamadım" diye bildiren ajan da `doubt` alır.
− Telefon aracı onay kartı açtıysa çağrının tamamı kullanıcı süresi sayılır.
− Kayıt yedeğe girmez; yeniden kurulumda sıfırdan birikir.

## Cihazda doğrulama
1. Ajana araç gerektiren bir iş yaptır. Ayarlar → Tanılama → "İşlerim nasıl gitti" 1 iş göstermeli.
2. Uzun bir işi durdur. İş orana girmemeli, alttaki "sayılmadı" cümlesinde görünmeli.
3. "Son günlerde ne kadar işi bitirebildin?" diye sor. Ajan `doctor` sayılarıyla cevap vermeli.
