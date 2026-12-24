# ADR-0049: Kamerayla fotoğraf (`camera_capture`)

Tarih: 2026-12-05 · Durum: reddedildi (kullanıcı 2026-12-05: fotoğraf sohbete zaten eklenebiliyor; kazanç küçük)

## Bağlam
PLAN §2 P2. Kullanım: "şu fişin fotoğrafını çek ve bütçeye ekle", "tahlil kâğıdını çek" (ADR-0045 tahlil taslağı).
Bugün kullanıcı fotoğrafı kendisi çekip sohbete ekliyor. Arka planda gizli çekim kabul edilemez.

## Karar (önerilen)
- **İzin yok, uygulama yok:** `MediaStore.ACTION_IMAGE_CAPTURE` intent'i ile sistem kamerası açılır; deklanşöre
  kullanıcı basar. `CAMERA` izni eklenmez (targetSdk 28'de intent için gerekmez; ekleseydik intent de izin isterdi).
  Yeni bağımlılık yok (CameraX yok).
- Araç `camera_capture` (grup `media`, `Risk.WRITE`, `needsUnlock`): dosya uygulamanın `cache/captures/` altına
  FileProvider URI ile yazılır; sonuç dosya yolu + küçültülmüş görüntü (`ImageContent`, en çok 1280 px) döner.
  Kullanıcı vazgeçerse `NEEDS_USER: the user cancelled`. Çekilen dosya 24 saat sonra silinir; kalıcı saklama
  ilgili aracın işi (ör. `health_lab_draft`).
- Ön/arka kamera seçimi ve sessiz çekim yok. Ekranda kamera açılmadan çekim olamaz (Android garanti eder).

## Sonuçlar
- Gizli çekim riski yapı gereği yok; manifest değişmez (FileProvider zaten varsa yalnız yeni yol eklenir).
- Kullanıcı telefonun başında olmalı; zamanlanmış görevde çalışmaz (açıklamada söylenir).

## Reddedilen
- CameraX ile arka planda çekim: yeni bağımlılık + `CAMERA` izni + gizlilik riski.
