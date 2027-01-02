# ADR-0148: Önce plan, PC'de ve telefonda

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) adım 20.

## Karar
1. Planlayan ajan yalnız okur ve sorar. **Tam onay açıkken bile** dosya yazamaz, değiştiren komut çalıştıramaz, ekrana ve GitHub'a dokunamaz. Kodu ajana güvenmez: her isteği Clavent geri çevirir.
2. PC'de plan kullanıcının kendi klasöründe yapılır ve kopya açılmaz. Kopyalar, ekip ve yarış ancak onaydan sonra kurulur. Vazgeçilen plan dosya, dal ya da kopya bırakmaz.
3. Ajan iki araçla konuşur: `ask_user` (seçenekli sorular) ve `give_plan` (adımlar, dosyalar, kim yapacak, ters gidebilecekler, nasıl denenecek, akılda olsun). Programların kendi plan modları
   kapatılır; her programda aynı kart çıksın diye.
4. Kullanıcı planı düzeltir, bir adımı konuşur, onaylar ya da vazgeçer. İşi yapanların hepsine **kullanıcının bıraktığı plan** gider. Ekipte adımın sahibi yazar, videoda adımlar sahnelerdir.
   Yapan ajan `plan_step` ile adımı yapıldı, başka yapıldı ya da atlandı diye işaretler. Yarışta işaret yoktur, çünkü sürümler ayrı yürür.
5. Bot bir kez planlar; onaylanan plan sonraki çalışmalarda da geçerlidir. Botun işi değişince plan düşer.
6. Programlar okumak için de izin sorabilir (Codex Windows'ta sorar). Planlarken yalnız `only_looks` listesindeki komutlar geçer: listeleme, okuma, arama ve Git'in okuyan komutları. Yönlendirme,
   değişken, iç içe komut ya da listede olmayan tek bir sözcük varsa geçmez.
7. Telefonda `PlanMode` sohbetin kendi motorundadır. Eski DSH'nin `/plan` komutu yeni motora taşınmamıştı; düğme vardı ama hiçbir şeyi kapatmıyordu. Artık yalnız `Risk.READ` araçlar, sorular ve
   `give_plan` çalışır, yardımcı ajan başlamaz. Durum uygulama kapanınca da durur. Onay tek tek işlemlere izin değildir; `PolicyEngine` yine sorar.
8. Yazı kutusundaki ajan adı düz yazıdır, plan bir anahtardır. İkisi de düğme gibi durunca Gönder ile karışıyordu (proje sahibi).

## Ölçüm
2 Ocak 2027, gerçek Claude Haiku ve Codex, tam onay açık. İkisi de web sayfası işinde rengi sordu, plan verdi; klasör boş kaldı. Pencere kapanıp açılınca plan duruyordu. Claude'un planı onaylandı,
dosya yazıldı, üç adım da işaretlendi. Codex'in planından vazgeçildi, klasör boş kaldı. 6. karardan önce Codex klasörü listeleyemiyordu; sonra var olan dosyayı okuyup tarzını planına yazdı.

## Sınırlar
- Düzeltilen planın bütün yapanlara gitmesi testle kanıtlıdır, gerçek ajanla denenmedi.
- Ekip, yarış ve bot planı testle kanıtlıdır, gerçek ajanla denenmedi.
- Telefonda sahte modelle, gerçek Blood çekirdeğinde denendi; cihazda denenmedi.
- Telefonda uygulamanın kendi okuma araçları ne kadar geniş okuyorsa plan da o kadar okur.
