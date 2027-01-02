# ADR-0139: Yazan her ajan git kopyasında çalışır, sonuç tek kayıtla alınır

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 7 ve adım 6.

## Karar
1. Git projesinde yazan her ajana `git worktree` ile ayrı klasör ve `clavent/<iş>/<parça>` dalı açılır: `%LOCALAPPDATA%\Clavent\kopyalar\<iş>\<parça>`.
   Tek ajanda da varsayılan budur; "Doğrudan klasörde" seçilebilir. Git yoksa tek ajan klasörde çalışır, iş dağıtılamaz.
2. Kaydedilmemiş değişiklik varsa sorulur. "Girsin" denirse geçici bir indeksle yan bir kayıt yapılır; kullanıcının klasörü, indeksi ve dalı değişmez, bu
   değişiklikler sonuca da katılmaz.
3. Parçalar kullanıcının klasörünün dışında, `git merge-tree` ile birleştirilir. Çakışınca durur, iki tarafın satırlarını gösterir. Biri tek başına alınabilir,
   öteki kopyasında kalır.
4. "Ana koda al" açık dala tek kayıt koyar (`merge --ff-only`). Git, kaydedilmemiş bir şeyin üstüne yazacaksa kendisi reddeder. Uzak depoya hiçbir şey gitmez.
5. Denetçi dosya yazamaz: Claude Code'un yazma araçları kapatılır, Codex salt okunur kipte açılır, hepsinde yazma sorusuna kart açılmadan hayır denir. Plan
   "denetçi kopya açmaz" diyordu; birleşik sonuç başka yerde durmadığı için okuma klasörü açılır ve orada yazılan hiçbir şey alınmaz.
6. Kopyalar bir gün durur. İçindeki iş alınmamışsa ya da kaydedilmemiş bir şey varsa silinmez.
7. Blood'un arayüz paketinde tek düzeltme yapılır (`pc/blood-ui.patch`): kaydırmayı koddan isteme sessizce yok sayılıyordu, sohbet sona inmiyordu. Paketin
   sürümü sabit olduğu için yama her indirmede aynı yere oturur, oturmazsa derleme durur.

## Sonuçlar
- Git 2.40 ve üstü gerekir (`merge-tree --merge-base`).
- Projenin git dışında tuttuğu dosyalar (indirilen paketler, derleme çıktısı, `.env`) kopyada yoktur; ajan gerekirse yeniden kurar.
- Çakışmayı bir ajana çözdürme yok; kullanıcı birini seçer ya da yazana söyler.
