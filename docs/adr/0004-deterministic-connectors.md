# ADR-0004: Deterministik YAML konektörler

**Durum:** Kabul · **Tarih:** 2026-11-02

## Bağlam
Abonelik kotası sınırlı; rutin işler (brifing, bildirim kaydı, tetikleyiciler) her seferinde LLM çağırmamalı.

## Karar
Konektör = tetikleyici + adımlar + değişkenler. Motor yorumlamaz, çalıştırır. Adımlar `phone-mcp` araçlarıdır ve
aynı `PolicyEngine`'den geçer. Özel adım `claude` gerektiğinde tek bir Claude çağrısı yapar.

```yaml
name: fatura-takip
trigger: { type: notification, pkg: com.whatsapp, contains: "fatura" }
steps:
  - tool: notification_read
  - tool: files_save
    args: { path: "/sdcard/Documents/fatura-${date}.txt", content: "${body}" }
  - tool: calendar_add
    args: { title: "Fatura öde", date: "${date+3d}" }
  - tool: notify
    args: { text: "Fatura kaydedildi" }
on_error: ask_user
```

Tetikleyiciler: cron/saat, bildirim, wifi/bt, şarj, pil seviyesi, uygulama öne geldi, konum, takvim, dosya değişti.
Zincirleme: `next:`, `on_success`, `on_error: ask_user`. Claude doğal dilden YAML üretir; kullanıcı önizler ve test çalıştırır.

## Sonuçlar
+ Hızlı, ucuz, tekrarlanabilir. − Yeni DSL'in parser/validator testleri gerekir.
