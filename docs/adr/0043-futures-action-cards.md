# ADR-0043: Vadeli kapat / kâr al / girişi geri çek kartları

Tarih: 2026-12-05 · Durum: kabul edildi (kullanıcı onayı 2026-12-05 gece: "Binance iptal / kâr al / kapat kartları burası da ok")

Güncelleme 2026-12-20 (ADR-0088): kullanıcı otomatik yönetimi açtıysa ajanın bu adımları uygulamanın açtığı pozisyonlarda
kart olmadan hemen yapılır. Kapalıyken ve kullanıcının kendi pozisyonlarında aşağıdaki kart düzeni geçerlidir.

## Bağlam
Ajan gerçek hesaptaki pozisyonu görüp "şunu kapat", "kârı şuraya al", "bekleyen girişi geri çek" diyebiliyor ama bunu
yalnız sohbette yazabiliyordu; kullanıcı Vadeli ekranında elle arıyordu. Stop sıkılaştırma ve kısmi kapatma için
`futures_stop_propose` kart deseni zaten var (ADR-0025): araç yalnız kart bırakır, emir Vadeli ekranında `ConfirmGate` +
biyometrik dokunuşla gider.

## Karar
- Yeni kart `Card.PositionAction(action = CLOSE | TAKE_PROFIT | CANCEL_ENTRY, positionId | proposalId, price, reason)`.
- Yeni araç `futures_action_propose`: yalnız kart bırakır ve bildirim atar; **hiçbir emir göndermez**. Kontroller:
  pozisyon açık ve aynı hesap bağlamında olmalı; kâr al fiyatı girişin kâr tarafında olmalı (aksi REFUSED); geri çekme
  yalnız PENDING bir gerçek giriş içindir.
- Yürütme Vadeli ekranında:
  - CLOSE → mevcut `closePosition`, `ActionBinding.close` ile biyometrik.
  - TAKE_PROFIT → yeni `OrderExecutor.setTakeProfit`, `ActionBinding.takeProfit(cardId, positionId, price)` ile biyometrik.
    Borsadaki pozisyona göre yeniden doğrulanır (kâr tarafı değilse H8 engeli, yaşam döngüsü ayrıştıysa R9).
    Yeni TP konur, eskileri kaldırılır.
  - CANCEL_ENTRY → mevcut `cancelPending`. Riski yalnız azaltır, bu yüzden biyometrik yok; düz onay penceresi gösterilir.
- Kart tek kullanımlıktır (`takeCard`). Engellenen sonuç kartı geri koyar. Kart başka hesap bağlamına aitse çalışmaz.

## Sonuçlar
- Ajan karar destek verir, son söz ve parmak izi kullanıcıda kalır. R/R eşikleri ve kurallar bu araçla değişmez.
- Yeni izin ya da bağımlılık yok. `PhoneTool` / `PolicyEngine` arayüzleri değişmedi.
- Aynı değişiklikte `futuresTools` içinde iki kez eklenen kağıt araçları teke indirildi (aynı adlı iki araç listede kalmıyor).
