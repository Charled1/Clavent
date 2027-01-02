# ADR-0134: Bütçe planı kartı

Tarih: 2027-01-02 · Durum: kabul edildi.

## Bağlam
"Gereksiz harcamaları azaltıp birikim yapmak istiyorum" isteğinde ajan limitleri tek tek koyuyordu. Kullanıcı değişikliği
toplu göremiyor, dayanağını bilmiyor ve tek adımda geri alamıyordu (#50, 5. bölüm).

## Karar
- `budget_draft` aracı yalnız taslak yazar. Cevabın altında Planı göster, Uygula ve Birlikte düzenle taşıyan kart çıkar.
- Dönem, ortalama harcama, gelir aralığı, eksik ay ve onay bekleyen banka hareketi telefonda kayıtlardan hesaplanır.
  Model bu sayıları yazmaz.
- Uygula yalnız kategori limitlerini ve aylık birikim payını değiştirir. Her değer geri okunur; biri tutmazsa hepsi
  eski haline döner.
- Kullanıcının taslaktan sonra değiştirdiği değere uygularken de geri alırken de dokunulmaz.
- Plan yazıldığı ay içinde uygulanır. Ay değişince eski plan açılmaz.

## Sonuçlar
- Son on iki plan `budget/drafts.json` içinde durur ve yedeğe girer.
- Ajan planı uygulayamaz. Tek limit istenirse eskisi gibi `budget_limit` çalışır.
