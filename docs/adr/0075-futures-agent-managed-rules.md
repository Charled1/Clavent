# ADR-0075: Vadeli kurallarını ajan yönetir, kullanıcı onaylar

Tarih: 2026-12-16 · Durum: kısmen değişti (onay şartı ADR-0079 ile kalktı) · ADR-0024 ve ADR-0043'ü tamamlar (onların emir kapısı ve kart kuralları geçerlidir).

## Bağlam

Kullanıcı kararı (2026-12-16): "vadeli alanında tüm kurallar agent tarafından yönetilecek tabi benim onayımla".
Bugüne kadar ajan yalnız iki yol biliyordu: `futures_rule_propose` ile uyarı kuralı eklemek / terfi kartı bırakmak ve
deney kanıtı güçlü R eşiği için kart bırakmak. THRESHOLD kartı bile uygulanmıyor, yalnız Vadeli ekranında kabul
ediliyordu; kaldıraç, marj modu, günlük sınır, zarar arası, tarama aralığı ve sanal sınırlar ajanın erişemediği
ayarlar olarak kalıyordu. Kullanıcı bu ayarları Ayarlar → Vadeli içinde metin alanlarıyla tek tek elle değiştiriyordu.

## Karar

1. **Ajan her vadeli ayarı önerebilir.** Önerilebilir ayarlar: R1–R9 eşikleri (R1, R2, R4, R6 işlem riski, R7a, R7b,
   R8b, R9 başabaş/kısmi kâr eşikleri), kaldıraç, marj modu, günlük işlem sınırı (R8a), zarar sonrası ara
   (R5 sayısı ve saati), tarama aralığı, sanal portföy limiti ve sanal analiz limiti.
2. **Öneri yolu tektir:** `futures_rule_propose`. Yeni `SETTING` türü bütün ayarları kapsar; `THRESHOLD` R eşikleri
   için genişletilmiştir (deney kanıtı kartı eskisi gibi çıkar; kanıt gerekçesi verilen doğrudan öneri de `SETTING`
   kartına dönüşür). Araç yalnız kart bırakır; **hiçbir ayarı kendisi değiştirmez.**
   Her öneri kartı şunları taşır: ayar, eski → yeni değer, tek cümlelik gerekçe ve yerelde türetilen kanıt özeti
   (bağlamdaki kapanan işlem sayısı ve zaman aralığı). Gerekçe ve kanıt, dersler ve işlem geçmişinden gelir;
   uydurma kanıt öneri sayılmaz.
3. **Her değişiklik kart + açık kullanıcı onayı ister.** Onay, Ayarlar → Vadeli içindeki onay bekleyen kartından
   (Vadeli ekranındaki karar kartı da aynı yolu kullanır) mevcut cihaz doğrulamasıyla verilir: `ConfirmGate` üzerinden
   `BiometricPrompt` (güçlü biyometri veya cihaz kimlik bilgisi). Bu, kuralları sıkılaştıran değişiklikler de
   dâhil her ajan önerisi için geçerlidir; yönü ne olursa olsun biyometrisiz uygulama yoktur. Reddetme de geçmişe
   yazılır ve hiçbir şey değiştirmez.
4. **Kodda var olan sabit tavanlar onaylansa bile aşılamaz.** Öneri anında ve uygulama anında aynı doğrulama çalışır:
   kaldıraç en fazla 125 (kaldıraç ayarı ve emir kapısı), R2 tamponu en fazla %100, H3 marjin oranı en fazla %100 ve
   H4 günlük kayıp oranı en fazla %100 (emir kapısı eşik doğrulaması); marj modu yalnız çapraz/izole; bütün eşikler
   sonlu, R4/R6/R7/R8b/R9 eşikleri negatif olamaz; günlük sınır, R5 sayısı/saati, tarama aralığı ve sanal sınırlar
   pozitif olmak zorundadır. Tavan üstü değer net bir ret mesajıyla reddedilir, kart oluşmaz.
5. **Geçmiş her kararı yazar:** kim (ajan/kullanıcı), ne zaman, eski → yeni, gerekçe ve onay yöntemi (biyometri).
   Reddedilen öneriler uygulanmış gibi değil, reddedildi olarak yazılır.
6. **Kullanıcıya kalanlar:** API anahtarı/secret, uç adresleri (testnet/gerçek) ve gerçek–demo geçişi yalnız
   kullanıcıdadır; ajan bunları öneremez ve değiştiremez. Gerçek emir her zaman ayrı onayla gider (ADR-0024 madde 1);
   H3/H4/H5 ve ücret gibi kapı tabanları bu ADR ile ajan önerisine açılmaz.

## Sonuçlar

- Ajan kuralları yönetir ama tek başına hiçbir kuralı uygulayamaz; son söz parmak iziyle kullanıcıdadır.
- Sert tavanlar öneri yolundan da aşılamadığı için onaylı bir öneri bile kapıyı kodun izin verdiğinden gevşetemez.
- `PhoneTool` / `ToolResult` / `PolicyEngine` arayüzleri ve sabit sınırlar değişmez; yeni bağımlılık yoktur.
  Yeni kart türü mevcut kart tablosunda JSON olarak saklanır; eski kayıtlar aynı kodla okunmaya devam eder.
