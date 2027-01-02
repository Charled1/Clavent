# ADR-0147: PC'de ayarlar, araç sunucuları, beceriler, tek GitHub girişi ve tam onay

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 8 ve adım 19.

## Karar
1. Ayarlar sayfası sekmelidir: Genel, İzinler, GitHub, Araçlar, Beceriler, Verilerim. Her sekme bir cümle ve birkaç satırdır.
2. **Tam onay vardır** (proje sahibi, 2 Ocak 2027). Açıkken komut, dosya, ekran, araç ve GitHub kartsız çalışır; yalnız para harcayan şey sorulur. `never.blood` yasakları, kapalı pencereler
   (banka, parola yöneticisi, terminal) ve seçilmemiş depolar açılmaz. Açık olduğu yazı kutusunun üstünde hep yazar. Kapalı gelir.
3. Araç sunucusu (MCP) Clavent'e bir kez eklenir. Programlara sunucunun kendisi değil, `clavent --link` verilir: her çağrı orada bekler, pencere "evet" derse geçer. Böylece izin, kapatma ve
   anahtar bütün programlarda aynı işler ve kullanıcının CLI ayar dosyalarına yazılmaz. Kapatma iş sürerken de geçerlidir.
4. Anahtar DPAPI ile kilitlenir. Yalnız sunucunun ortamına ya da `curl`ün girişine konur; listeye, kayda, yedeğe ve komut satırına girmez.
5. Beceri Clavent'in klasörüne kopyalanır, sürümü sabittir. Ajanlara adları ve ne işe yaradıkları söylenir, metni `skill` aracıyla okunur. Codex araç sunucusunun yönergesini okumadığı için
   liste ona oturum yönergesinde verilir.
6. GitHub adresinden gelen şey indirilir, içinde ne olduğu gösterilir, kullanıcı eklemeden hiçbir şeyi çalışmaz. Ajan da `add_skill` ve `add_tool_server` ile isteyebilir; aynı kart çıkar.
7. GitHub girişi `gh` programınındır. Ajan anahtarı görmez, `github_read` ve `github_write` araçlarıyla Clavent'e sorar. Kullanıcı hiçbirini, hepsini ya da seçtiklerini açar. Okumak sorulmaz,
   değiştiren her şey kart ister. Zorla gönderme ve silme yoktur. Gelen yazı güvenilmez diye işaretlenir; anahtara benzeyen metin dışarı gitmez.
8. "Burada çalış" depoyu kullanıcının `Clavent` klasörüne indirir ve orada yeni iş açar.

## Ölçüm
2 Ocak 2027, gerçek Claude Haiku, Codex ve OpenCode, tam onay açık:

| İş | Claude | Codex | OpenCode |
|---|---|---|---|
| Bir kez eklenen sunucunun aracını çağırdı, beceriye uydu | evet | evet (5. karardan önce beceriyi okumadı) | evet |
| GitHub'dan beceri ekledi | evet | evet | evet |
| Açık özel depoyu okudu, seçilmeyeni okuyamadı | evet | evet | denenmedi |

Tam onay kapalıyken gerçek Claude bir kayıt açmak istedi, kart çıktı, "İzin verme" denince GitHub'da kayıt açılmadı.

## Sınırlar
- Seçilmeyen depo kuralı Clavent'in araçları içindir. Ajan kendi komutuyla `gh` ya da `git` çalıştırırsa bu bir komuttur: tam onay kapalıyken sorulur, açıkken sorulmaz.
- Ödeme, aracın ve düğmenin adından, komutta bilinen ödeme adreslerinden tanınır. Adı bunu söylemeyen bir araç kaçabilir.
- GitHub'a gönderme, yorum ve PR sahte programla ve yerel depoyla denendi, gerçek GitHub'da denenmedi.
