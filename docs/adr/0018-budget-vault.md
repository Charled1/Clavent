# ADR-0018 — Bütçe kasası: Obsidian notu asıl kayıt

Tarih: 2026-11-15 · Durum: kabul

## Bağlam
Kullanıcı ay sonunu getiremiyor, paranın nereye gittiğini göremiyor. Harcamaları o an sohbette söyleyecek; planı ajan
kuracak; diğer asistanlar (Obsidian'ı okuyan) kayıtları görüp yorum ekleyebilmeli. Telefonda her an "bugün ne kadar
harcayabilirim" sayısı görünmeli (widget, sabah özeti). Spec: `docs/superpowers/specs/2026-11-15-budget-design.md`.

## Karar
- Kayıt yeri: `<ekran hafızası klasörünün üstü>/Bütçe/YYYY-MM.md`, ayda bir Markdown notu. Asıl kayıt bu dosya; uygulamada
  kopya yok. Ekran hafızası kapalı olsa da aynı klasör kullanılır.
- Uygulama yalnızca `## Plan` (`| Kalem | Tür | Tutar |`) ve `## Kayıtlar` (`| Tarih | Tutar | Tür | Kategori | Açıklama | Ödeme |`)
  tablolarını yeniden yazar. Diğer her satır (Notlar, yorumlar, başka başlıklar, okunamayan tablo satırları) yerinde kalır.
  Her yazımdan önce dosya kilit altında yeniden okunur.
- Yeni ayın notu geçen ayın planıyla açılır. Sabit gider ve gelir kayıtları planı günceller; sabit ödemeler günlük
  sınırdan ikinci kez düşülmez; yatırım kayıtları birikim hedefine sayılır.
- Araçlar (`budget_add/status/edit/remove/plan`, grup `budget`) PolicyEngine'den geçer: status READ, diğerleri WRITE.
  Claude Code izin listesine eklenir (`ClaudeConfig.BUDGET_TOOLS`): kullanıcı bütçeyi ajana bıraktı, kendi söylediği
  harcamanın kaydı için onay sorulmaz. Para hareketi yok; yalnızca kullanıcının kendi notu değişir.
- Düzeltme/silme, `budget_status`'un gösterdiği tutarı (`expected_amount`) ister; dosya arada değiştiyse değişiklik yapılmaz.
- `budget_status` çıktısı `<untrusted source="budget">` içinde: not paylaşılan depolamada ve başka uygulamalar yazabiliyor.
- Tutarlar loglanmaz.

## Sonuçlar
- Paylaşılan depolamada: depolama izni olan uygulamalar bütçeyi okuyabilir. Kullanıcı bunu istiyor (diğer asistanlar).
- Biri tablo biçimini bozarsa o satır hesaba girmez; `budget_status` "Okunamayan satır: N" der.
- Banka bildirimleri ve SMS'ler hâlâ kasaya girmez (ADR-0013); bütçe yalnızca kullanıcının söylediğiyle dolar.

## Reddedilenler
- Uygulama içi depo + Obsidian kopyası: diğer asistanların düzeltmeleri geri dönmezdi.
- Uygulama kodu olmadan yalnızca Claude: widget ve sabah özetinde günlük sayı olmazdı.

## Ek — Yatırımlar (tablet uygulaması)
- Asıl kayıt kullanıcının tabletindeki uygulama. Telefon `GET /api/portfoy` ile okur ve `Bütçe/Yatırımlar.md`'ye yazar:
  Özet, Hisseler, Fonlar, Kripto her çekimde yeniden yazılır; `## Geçmiş` günde bir satır tutar; `## Notlar` ve diğer
  bölümler korunur. Uygulamanın `toplam_*` alanları yalnızca hisseleri kapsar; genel toplam üç sınıfın toplamıdır.
- Adres yalnızca Ayarlar'dan, kullanıcı tarafından girilir; yalnızca tailnet adresi (100.64.0.0/10 ya da `*.ts.net`),
  `/terminal` hiçbir zaman. Claude adresi değiştiremez; `portfolio_status` yalnızca bu adrese GET atar, yönlendirme izlemez.
- Şifresiz HTTP yalnızca `network_security_config.xml`'deki tailnet alanı (`<tailnet-name>.ts.net`) ve yedek IP için açık;
  bağlantıyı Tailscale (WireGuard) şifreler. Android bu dosyada IP aralığı kabul etmediği için IP değişirse yeniden derleme
  gerekir; MagicDNS adı önerilen adrestir.
- Günlük çekme Claude'suz: KeepAlive döngüsü 19:00'dan sonra günde bir kez. Başarısızlıkta not değişmez; loga yalnızca
  "portfolio fetch failed" yazılır, tutar yazılmaz.
- `portfolio_status` çıktısı `<untrusted source="portfolio">` içinde (paylaşılan not).
