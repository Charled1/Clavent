# ADR-0017: Takvim okuma aracı

Tarih: 2026-11-14 · Durum: kabul edildi

## Bağlam
Sabah brifingi ve sabah kartı günün planını göremiyordu; asistan "bugün ne var" sorusuna cevap veremiyordu.

## Karar
- Yeni araç `calendar_events(from, to)`: Android takvim sağlayıcısından (`CalendarContract.Instances`) aralıktaki
  etkinlikleri okur. Risk READ, grup `calendar`; PolicyEngine'den geçer. En çok 31 gün, 50 etkinlik.
- İzin: `READ_CALENDAR` (çalışma zamanı izni). Ayarlar > Asistan > "Takvime erişim" satırı ister; kapatmak uygulama
  ayarlarını açar. İzin yoksa araç hata vermez, "izin yok" metni döner.
- Etkinlik metni davetlerden gelebilir: sonuç `<untrusted source="calendar">` içinde döner.
- Yazma yok: etkinlik oluşturma/silme kapsam dışı (kullanıcı kararı). `WRITE_CALENDAR` istenmez.
- Yeni bağımlılık yok.

## Sonuçlar
- Brifing ve sabah kartı istemleri takvimi kapsar; kayıtlı görevlerin istemleri taşınmaz.
- Hatırlatıcılar takvime değil, otomasyonun tek seferlik tetikleyicisine yazılır.
