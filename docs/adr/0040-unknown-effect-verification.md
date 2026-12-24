# ADR-0040: Bilinmeyen sonuç ve doğrulama

**Durum:** Kabul · **Tarih:** 2026-11-28 · Kural 1 (`PhoneTool`/`ToolResult` arayüzü) gereği.
Spec: `docs/superpowers/specs/2026-11-28-ownership-verification-design.md`, plan: `docs/superpowers/plans/2026-11-28-ownership-verification.md`.

## Bağlam
PLAN-2026-11-28 §C 11–12 (OpenCode araştırması). Yan etkili bir çağrı çalışırken koparsa ya da istisna atarsa sonuç
`FAILED` dönüyordu. Model bunu "olmadı" sanıp aynı aksiyonu tekrarlıyor; bir mesaj iki kez gidebilir. Ayrıca `CHANGED`
yalnızca "ekran değişti" demek; aksiyonun istenen sonucu verdiğine kanıt değil.

## Karar
- `Effect`'e `UNKNOWN` eklenir: yan etki olmuş da olabilir, olmamış da. Modele `isError=true` ile gider; metin önce
  ekranı okuyup kontrol etmesini söyler.
- `ToolResult`'a `verification: Verification? = null` eklenir (`VERIFIED / UNVERIFIED / CONTRADICTED`). Yalnızca
  sonucunu geri okuyan araçlar doldurur; null "kontrol edilmedi" demektir ve sayımda kanıtsız sayılır.
- Araç çıktısı: `effect: X, verification: Y` soneki ve `_meta.verification`.
- `PhoneTool` ve `PolicyEngine` değişmez. Yeni bağımlılık yok.

## Sonuçlar
- İki ek de varsayılanlı: mevcut araçlar dokunulmadan derlenir.
- Kapsamlı `when (effect)` kullanan yerler `UNKNOWN` dalını ele almalıdır.
- Ledger, tekrar kartı ve sohbet turu kuşağı bu tiplerin üstüne kuruludur (spec §3, §6).
