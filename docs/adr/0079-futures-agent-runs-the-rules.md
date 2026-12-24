# ADR-0079: Vadeli kurallarını ajan kendisi belirler ve uygular

Tarih: 2026-12-19 · Durum: kabul edildi · ADR-0075'in onay şartını kaldırır (2, 3 ve 5. maddeleri); sabit tavanlar ve
kullanıcıya kalanlar (4 ve 6. maddeler) geçerlidir.

## Bağlam

ADR-0075 ajanın yalnız kart bırakmasına izin veriyordu; her ayar parmak izi bekliyordu. Kullanıcı kararı (2026-12-19):
"hayır ajan kendi kurallarını yapacak tüm ayarlarda kendisi düzenleyecek. Ne anlamı kalır o zaman agentin". Riski artıran
değişiklikler (kaldıraç, işlem başına risk, günlük sınır) ayrıca soruldu; seçilen yanıt: "Hepsini kendisi uygulasın".

## Karar

1. **Değişiklik hemen geçerlidir.** `futures_rule_propose` (adı eski izin listeleri bozulmasın diye kalır) bütün vadeli
   ayarlarını ve öğrenilen kuralları doğrudan değiştirir. Öğrenme döngüsü de kanıt eşiği dolunca kart bırakmaz, uygular:
   kaybettiren uyarı kuralı engelleyici olur, deneyde daha iyi çıkan eşik yürürlüğe girer.
2. **Tek yol `AgentRules`'tır.** Araç, öğrenme döngüsü ve geri alma aynı sınıftan geçer. Her değişiklik geçmişe eski → yeni
   değer, gerekçe ve varsa sayılmış kanıtla yazılır.
3. **Kullanıcı haber alır ve tek dokunuşla geri alır.** Her değişiklikte bildirim gider; "Geri al" bildirimde (kilit açılarak)
   ve Vadeli ayarlarındaki "Son kararlar" listesindedir. Değer o arada yeniden değiştiyse geri alma hiçbir şeyin üstüne yazmaz.
4. **Ajan kullanıcıyla ve kendisiyle inatlaşmaz.** Kullanıcının geri aldığı değere ve o yönde daha ötesine 14 gün dönülmez;
   değişen bir ayar, sonucu ölçülebilsin diye 24 saat yerinde kalır. İkisi de kullanıcı sohbette açıkça isterse aşılır
   (`asked_by_user`). Öğrenme döngüsü, geri alınan bir değişikliği aynı kanıtla hiç yinelemez; kanıt yalnız son
   değişiklikten sonraki işlemlerden sayılır.
5. **Sonuç ölçülür.** Her değişikliğin yürürlükte olduğu sürede açılan işlemlerin sayısı ve ortalama R'si hem kullanıcıya
   hem ajana gösterilir (`futures_lessons` → `settingChanges`).
6. **Değişmeyenler.** Her gerçek emir ayrı parmak izi ister ve onay metni artık kaldıracı ve stoptaki kaybı da yazar. Koddaki
   tavanlar, H3/H4/H5 tabanları, hardline ve emir kapısı aynıdır. API anahtarı, uç adresleri, gerçek/demo geçişi ve taramanın
   açılması kullanıcıdadır. Kayıtlı kurallar okunamıyorsa işlem kapalı kalır ve ajan bunu açamaz.

## Sonuçlar

- Yeni onay kartı oluşmaz. Güncellemeden önce bırakılmış kartlar eski sözüyle (parmak izi) kullanılabilir; aynı ayar için ajan
  karar verince düşer.
- Kötü bir karar sanal işlemleri ve emir önerilerinin büyüklüğünü hemen etkiler; gerçek parayı ancak kullanıcının imzaladığı emir
  etkiler.
- `RuleChange` kaydına isteğe bağlı alanlar eklendi (`learned`, `rule`, `evidence`, `undoes`, `lessonsUsed`); kayıtlar JSON
  olduğundan şema değişmez, eski satırlar okunur.
