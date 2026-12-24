---
name: belge-olusturucu
description: Creates native PDF, DOCX and XLSX files on the phone with document_create (Android PdfDocument plus Office Open XML, no forge library); exact JSON model, examples and error fixes.
---

# Belge oluşturucu

Amaç: telefonda PDF, Word (.docx) ve Excel (.xlsx) dosyası üretmek. `document_create` aracı bunu
yerli olarak yapar: PDF Android'in PdfDocument motoruyla, DOCX/XLSX Office Open XML paketi olarak
zip ile yazılır. Forge native kütüphanesi gerekmez; kütüphane yokken bile çalışır.

## Ne zaman kullanılır

- Kullanıcı bir rapor, belge, tablo veya dosya isterse ("PDF yap", "Excel'e dök", "Word belgesi hazırla").
- PowerPoint (.pptx) veya grafik içeren belge gerekirse bu araç yetmez; forge tabanlı `doc_create`
  gerekir. Sade metin/tablo belgelerinde her zaman önce `document_create` kullan.

## Araç alanları

| Alan | Tür | Zorunlu | Not |
|---|---|---|---|
| format | metin | evet | pdf, docx veya xlsx. |
| title | metin | hayır | Belge başlığı; en fazla 120 karakter. PDF/DOCX'te ilk sayfada görünür, XLSX'te sayfa adı olur. |
| blocks | liste | evet | İçerik blokları; 1–200 arası. Aşağıdaki blok tipleri. |
| output | metin | hayır | Yazılacak yol. Uzantısı formatla eşleşmeli (.pdf/.docx/.xlsx). Varsayılan: /sdcard/Download/Clavent/ altında başlıktan türeyen bir ad. |

Dosya bittiğinde sonuç metni yolu söyler ve dosya sohbette tıklanabilir kart olarak açılır; kullanıcıya
yolu ayrıca yazmana gerek yok, kartı göster.

## Blok tipleri

| type | Alanlar | Not |
|---|---|---|
| heading | text (zorunlu), level (1–3, varsayılan 1) | Başlık. DOCX'te Heading stili, PDF'te büyük puntolu satır. |
| paragraph | text (zorunlu) | Düz paragraf. |
| bullet | text (zorunlu) | Madde işaretli satır. |
| table | headers (zorunlu), rows (zorunlu) | Başlık satırı + veri satırları. |
| page_break | (alan yok) | Yeni sayfa (PDF/DOCX); XLSX'te boş satır. |

Hücreler (headers ve rows içindeki her öğe) iki türden biri olur: metin veya sayı.
JSON'da metin tırnak içinde, sayı tırnaksız yazılır. Sayılar XLSX'te sayısal hücre olur; DOCX ve
PDF'te metin olarak basılır. Her satır, başlıktaki hücre sayısı kadar öğe içermeli.

Sınırlar: title en fazla 120 karakter; blocks en fazla 200; metin blokları en fazla 5000 karakter;
hücre metni en fazla 1000 karakter; tablo en fazla 20 sütun ve 500 satır; tüm belirtim en fazla
256000 karakter. Bilinmeyen alan içeren blok reddedilir.

Metinler aynen yazılır: Türkçe karakterler (ğ, ü, ş, ö, ç, İ, ı) korunur; & ve < gibi işaretler
XML'de kaçışlanır, belge içinde bozulmaz.

## Format notları

- PDF: A4 sayfa, başlık ve başlıklar büyük puntolarla, tablolar çizgili hücrelerle basılır. Uzun
  metin ve tablolar sayfalara bölünür; tablo bölünürse başlık satırı yeni sayfada tekrarlanır.
- XLSX: tek çalışma sayfası. Sayfa adı başlıktan gelir (en fazla 31 karakter; []:*?/\ işaretleri
  atılır), başlık yoksa Sheet1 olur. Metin blokları tek hücreli satırlar, tablolar başlık + satırlar,
  page_break boş satır olarak yazılır.
- DOCX: A4 düzen, Title/Heading stilleri, gerçek madde işareti numaralandırması ve kenarlıklı
  tablolar (başlık hücreleri kalın).

## Örnekler

### PDF rapor (başlık, metin, madde, tablo, sayfa sonu)

```json
{"format": "pdf", "title": "Şube Satış Raporu", "blocks": [{"type": "heading", "text": "Özet"}, {"type": "paragraph", "text": "Şubat ayında tüm şubelerde satışlar geçen yılın aynı dönemine göre artış gösterdi. ğüşöçıİ karakterleri bu cümlede bilerek duruyor."}, {"type": "bullet", "text": "Toplam satış: 42 şube"}, {"type": "table", "headers": ["Şube", "Satış", "Hedef"], "rows": [["Kadıköy", 12500, 12000], ["Beşiktaş", 9800, 10000]]}, {"type": "page_break"}, {"type": "heading", "text": "Notlar", "level": 2}, {"type": "paragraph", "text": "Hedefi tutturamayan şubeler için mart ayında destek planı hazırlanacak."}]}
```

### XLSX tablo (sayı hücreleri sayısal kalır)

```json
{"format": "xlsx", "title": "Şubat Satışları", "blocks": [{"type": "table", "headers": ["Ürün", "Adet", "Birim Fiyat", "Toplam"], "rows": [["Kalem", 12, 25.5, 306], ["Defter", 5, 40, 200]]}]}
```

### DOCX belge (başlık, madde, kaçışlanan metin, tablo)

```json
{"format": "docx", "title": "Toplantı Notları", "blocks": [{"type": "heading", "text": "Gündem"}, {"type": "bullet", "text": "Bütçe gözden geçirme"}, {"type": "paragraph", "text": "Toplantı 14:00'te başladı; & < > işaretleri de kaçışlanmalı: A & B <C>"}, {"type": "table", "headers": ["Konu", "Sorumlu"], "rows": [["Bütçe", "Ayşe"]]}]}
```

## Doğrulayıcı hata mesajları ve çözümleri

| Hata mesajı | Çözüm |
|---|---|
| format must be one of pdf, docx, xlsx | format alanını pdf, docx veya xlsx yap (pptx bu araçta yok). |
| blocks is required | blocks listesini gönder. |
| document spec is longer than 256000 characters | Belgeyi kısalt: metinleri ve satırları azalt. |
| title must be at most 120 characters | title alanını kısalt. |
| title must not contain control characters | title alanındaki görünmez/satır kontrol karakterlerini kaldır. |
| blocks must hold 1 to 200 entries | En az bir, en fazla 200 blok gönder. |
| blocks[N] must be an object | Her bloğu {type: ...} biçiminde bir nesne yap. |
| blocks[N].type is required | Her bloğa type alanı ekle. |
| blocks[N].type must be one of heading, paragraph, bullet, table, page_break | type değerini listedekilerden biriyle değiştir. |
| blocks[N] has unknown field(s): X | X kabul edilmiyor; bloğun izinli alanları dışına çıkma (heading: type/text/level, diğer metin blokları: type/text, table: type/headers/rows, page_break: yalnız type). |
| blocks[N].text is required | Metin bloğuna text alanı ekle. |
| blocks[N].text must not be blank | Boşluktan ibaret olmayan metin yaz. |
| blocks[N].text must be at most 5000 characters | Metni kısalt ya da birden çok bloğa böl. |
| blocks[N].text must not contain control characters | Metindeki görünmez kontrol karakterlerini kaldır. |
| blocks[N].level must be an integer | level alanını tam sayı yaz. |
| blocks[N].level must be 1, 2 or 3 | level değerini 1, 2 veya 3 yap. |
| blocks[N].headers must be an array of 1 to 20 cells | headers alanını 1–20 hücreli liste yap. |
| blocks[N].headers[J] must be a string or a number | Hücreyi metin ya da sayı yap (nesne/liste/boş değer olmaz). |
| blocks[N].headers[J] must be at most 1000 characters | Hücre metnini kısalt. |
| blocks[N].rows[R][C] must be a finite number | Sayı olmayan metin yerine ya tırnaklı metin ya da sonlu sayı yaz. |
| blocks[N].rows is required | Tabloya rows alanı ekle. |
| blocks[N].rows must be an array | rows alanını liste yap. |
| blocks[N].rows must hold 1 to 500 rows | En az bir satır yaz, en fazla 500 satırda kal. |
| blocks[N].rows[R] must have K cells like the headers (was M) | Satırdaki hücre sayısını başlıktaki sayıyla eşitle. |
| FAILED: output must end with .pdf for format pdf (formatla değişir) | output yolunun uzantısını formatla eşleştir. |
| REFUSED: ... private folder / depolama izni yok | Dosya paylaşılan depolama dışında ya da izin kapalı; varsayılan konumu kullan ya da kullanıcıdan Dosya iznini açmasını iste. |
