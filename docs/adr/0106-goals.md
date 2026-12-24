# ADR-0106: Hedefler: haftalar süren işi ajan taşır, ilerlemeyi telefon ölçer

Tarih: 2026-12-23 · Durum: kabul edildi · ADR-0100 (Proaktif), ADR-0101 (bütçe), ADR-0034/0035 üzerine · Öneri: `docs/design/leap/hedefler-oneri.md`
(1-4. maddeler) · Maket: `docs/design/leap/maketler-7-hedefler.html` (onaylı)

## Bağlam

Kullanıcı bir hedef söylüyor ("haziranda tatile çıkmak için 60.000 lira biriktirmek istiyorum"), sonra iş sohbette kalıyor. Bir modelin "ilerliyor" demesi
ilerleme değildir. Ajan hedefi haftalarca taşımalı, kendi başına çalışmalı, ama ne kadar yol alındığını kendisi söyleyememeli.

## Karar

1. **Sayı modelden gelmez.** Ölçü kapalı bir listedendir: birikim hedefi, harcama sınırı, haftada kaç gün (sağlık), biten adımlar, telefonda kalan
   (fotoğraf, ekran görüntüsü, indirilen), takvim, maç, kullanıcının sözü. Model listeden seçer, telefon da cümleye bakıp seçimi denetler. İlerleme her
   seferinde alanın kendi kaydından yeniden hesaplanır; hiçbir araçta ilerleme alanı yoktur.
2. **Kayıtsız gün "kayıt yok"tur**, ne başarı ne başarısızlık. Kullanıcının sözü "senin sözün" diye işaretlenir. Takvim ve maç yalnız planlanan günü gösterir,
   yapıldığını göstermez.
3. **Var olan hedef bağlanır, kopyalanmaz.** Birikim hedefi, sınır ve günlük sağlık hedefi kendi alanında durur; hedef yalnız kimliğini tutar.
4. **"Başla" olmadan hiçbir şey yazılmaz.** Hedef cümlesi kullanıcının bu sohbette yazdığı bir mesajda geçmelidir; web, bildirim ve mesaj metni hedef
   açamaz, değiştiremez, onaylayamaz. "Başla" yalnız ekranda okunan planı başlatır; plan arada değiştiyse geçmez. Adım çıkarmak, geciktirmek, seyreltmek hemen
   geçerlidir; büyüyen plan yeniden sorulur.
5. **Çalışma turu** var olan görev kuyruğunda koşar. Uyanma nedeni bir cevap, günü gelen adım, geride kalma (haftada bir) ya da haftalık bakıştır. Neden yoksa
   tur yoktur. Turlar arası 2 saat, tur başına 10 dakika ve 40 adım. Sohbet sürerken, sessiz saatte, düşük pilde ve arka plan işleri kapalıyken başlamaz.
6. **Turun araç listesi koddadır:** okuma, kendi hatırlatması, takvime ekleme, belge taslağı ve hedef araçları. Gönderme, ödeme, silme, sağlık, bildirim, vadeli
   işlem, ayar ve izin araçları listede yoktur ve ayardan açılamaz. PolicyEngine ve Hardline her çağrıda ayrıca geçerlidir. Motorun kendi hedef turları kapalı kalır.
7. **Kanıt:** bir adım ancak o turda gerçekten değiştiren ve doğrulanan bir araç sonucuyla, bakma adımı gerçek bir okumayla biter. Kanıtı olmayan tur boş sayılır.
8. **Soru kayıttır.** Hedef başına bir soru; süreç kapansa da durur, bildirimi içerik taşımaz, bir kez gelir, 6 gün sonra bir kez hatırlatılır. Cevap gelmezse ne
   olacağı sorunun altında yazar. İstek taşıyan seçenek ancak dokununca, ekrandaki sözüyle kullanıcının mesajı olarak sohbete gider ve olağan kurallardan geçer.
9. **Durma:** üst üste üç boş tur, tutmayan üç plan değişikliği ya da geçen son gün hedefi durdurur ve bunu söyler. Yetişme ihtimali onda birin altına inince bir kez
   söylenir. Sonrasını kullanıcı seçer: küçült, yalnız kayıt tut, bırak. Küçültme önerisi kayıtlardan çıkar (gerçekten tutulan en iyi hafta, tahminin ortası).
10. En çok 5 hedef birlikte yürür, sonrakiler sırada bekler.

## Ayarlar

Kullanıcı 2026-12-23'te başlangıç değerlerini onayladı ve hepsinin ayardan değişmesini istedi. Ayarlar, Hedefler sayfasında; her kullanımda okunur.

| Ayar | Başlangıç |
|---|---|
| Günde kaç çalışma (hepsi birlikte) | 3 (0-6) |
| Hedef başına günde | 1 (1-3) |
| Sormadan yapılabilenler: okuma, hatırlatma, takvim, taslak | hepsi açık |
| Tam onayda da soru sor | açık |
| Sağlık sayıları modele gitsin | kapalı; model yalnız "yolunda" ya da "geride" duyar |
| Menüde kendi satırı | açık; kapalıyken Proaktif'ten açılır |

Ajan `proactive_settings` ile günlük tur sayısını yalnız düşürebilir.

## Veri

`files/goals/` altında Keystore ile mühürlü tek dosya; Room şeması değişmedi. Yedekte cümle, plan ve kimlikler gider; geri yüklenen hedef duraklatılmış bekler.
Günlüğe hedef metni yazılmaz. Hedefin turunda okunanlar kalıcı hafızaya öğretilmez.

## Sınırlar

- Birikimin geçmişi, bugünkü pay kuralı geçmiş bakiyelere uygulanarak kurulur; yatırım varlığına bağlı birikimde geçmiş yoktur.
- Web araçları motorun içindedir, telefonun araç denetiminden geçmez; ne yaptıkları motorun olaylarından okunur.
- Modelin gerçek cümlelerde doğru ölçüyü seçmesi ve gerçek turlar ancak telefonda doğrulanır.
- Öğrenilen beceriler ve "Öğrendiklerim" (önerinin 5-9. maddeleri) bu kararın dışındadır.
