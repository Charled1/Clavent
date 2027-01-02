# ADR-0155: Eksik anahtar sohbette istenir, doğrudan kasaya gider

Durum: kabul · 2027-01-02 · [Tasarım](../design/ajan-getirir/README.md), izin kartının (ADR-0152) anahtar için olanı

## Sorun
Anahtar yoksa ajan kullanıcıyı Ayarlar'a yolluyordu; iş orada ölüyordu. Binance sayfası anahtarı önce saklayıp sonra deniyordu.

## Karar
1. **Kartı uygulama çizer, içini yalnız kullanıcı doldurur.** Araç sonucu `KEY_CARD <yer>:` satırı taşır; yer bir kimliktir
   (`binance`, `mail`, `model.openai`, `service.…`), anahtar değildir. Satır yalnız sonucun en başında sayılır, bu yüzden web
   sayfası ya da posta kart çizdiremez.
2. **İki yol.** Anahtarsız yürüyemeyen araç, onay sorulmadan **önce** kartı getirir (`KeyGate.lacking`). Ajan da `key_ask` ile
   kendisi getirir: kullanıcı "Binance'i bağla" deyince ya da servis eski anahtarı geri çevirince.
3. **Önce dene, sonra sakla.** Binance'te para çekebilen, vadeli izni kapalı, tanınmayan ya da cevap alınamayan anahtar
   saklanmaz. Model servisinde ret ve sessizlik saklatmaz. E-posta zaten denenip saklanıyordu. API servisinde deneme yoktur:
   her çağrı kotadan düşer, yanlış anahtar ilk çağrıda söylenir.
4. **Anahtar modele, araç girdisine, sohbete, bildirime ve kayda girmez.** Alan kapalı yazılır, kaydedilen durumda tutulmaz,
   denemeden sonra silinir. Modele yalnız "kabul edildi, devam et" denir.
5. **Nereye gittiği yazılır.** Model ve API servisinde kart, anahtarın gönderileceği adresi gösterir.
6. **İş kaldığı yerden sürer**, kart bir satıra iner: "Binance bağlandı". Anahtar silinirse satır da gider.
7. **Hayır o gün geçerlidir.** Ajanın kendi çağırdığı kart bunu aşar, çünkü kullanıcı istemiştir. Arka plan işi kart göstermez.
8. **Yetki değişmez.** Kart gerçek emir iznini açmaz, hesabı değiştirmez, onay modunu değiştirmez.

## PC
`pc/app/vault.blood`: Google anahtarı ve araç sunucularının ayarları. Anahtar panodan alınır, denenir, Windows hesabıyla
kilitlenir. Ajanın çağrısı süresiz bekler ve aynı yerden sürer. Ajanın eklediği sunucu ayar istiyorsa Ayarlar'a yollamaz, kart
aynı yerde çıkar; sunucu değerler gelince denenir. Programlar (Claude, Codex…) kendi girişini kendi yapar; kart onlar için yoktur.

## Sınır
- Kullanıcı anahtarı sohbete kendisi yazarsa kart bunu engellemez; ajan sohbette anahtar istemez.
- PC'de Google dışındaki yanlış bir değer, sunucu yeniden denenene kadar kilitli dosyada kalır.
- Eşleştirilen telefonda PC'nin kasa kartı gösterilmez; anahtar PC'de verilir.
