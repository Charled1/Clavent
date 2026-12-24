# ADR-0026: Kalıcı otomasyon kuyruğu ve çalışma defteri

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

Mevcut `TaskRunner` yalnızca coroutine `Mutex` kuyruğu kullanıyordu. Süreç ölürse bekleyen işler kayboluyor,
yarıda kalan çalışmanın sonucu bilinmiyor ve kullanıcıya tek bir `lastResult` gösteriliyordu. Bildirim tetikleyicileri
için süreklilik/dedup ve şablon adımları için kalıcı durum da yoktu.

## Karar

- Her çalıştırma bir `TaskRunRequest` anlık görüntüsü olarak kuyruğa alınır: prompt, motor, çözümlenmiş
  sağlayıcı/model/efor rotası, izin listesi, hatırlatıcı bayrağı ve tetikleyici anahtarı bu anda sabitlenir.
  Sonradan görev/şablon düzenlemeleri kuyruktaki yetkiyi değiştirmez.
- `task-queue.json` atomik yazılır; `task-queue.json.bak` son bilinen iyi değeri tutar. İkisi de bozulursa kuyruk
  okunmaz ve üzerine yazılmaz. Bekleyen işler en fazla 200 ile sınırlıdır; sınır dolduğunda yeni iş reddedilir,
  sessizce düşürülmez. Terminal geçmiş ayrıca en fazla 500 kayıt tutar.
- Kuyruk FIFO'dur. `QUEUED → RUNNING → SUCCEEDED|FAILED` geçişleri kalıcıdır; yalnızca bekleyen iş iptal
  edilebilir. Başarısız/iptal iş aynı yetki anlık görüntüsüyle yeniden kuyruğa alınabilir.
- Yeniden başlatmada `RUNNING` kayıt otomatik tekrar çalıştırılmaz; yan etkisi tamamlanmış olabileceği için
  `FAILED / interrupted` olur ve kullanıcı açıkça retry seçer. Kalıcı PID + kernel start-time ile doğrulanmış
  hayatta kalan süreç ağacı önce sonlandırılır; PID yeniden kullanılmışsa ilgisiz süreç öldürülmez.
- Görevler, şablonlar, kuyruk ve yedek/geçici dosyaları motorun korumalı yollarındadır. Kuyruktaki izinler yine
  `TaskCalls` allow-list'i ile sınırlıdır; kullanıcının Ask/Autonomous/tam onay modu görevleri otomatik onaylamaz.
  Legacy motorlar da çalıştırma başına bearer + grant kullanır. Kuyruk prompt/sonuçlarında JSON-aware sır redaksiyonu
  uygulanır.
- Bir dakikalık hatırlatıcı alarmı doğrudan bildirim göndermez; aynı kuyruğa yazar. Böylece alarm ve döngü yarışında
  ikinci kez çalışma/hatırlatma oluşmaz.
- Şablon çalıştırmaları aynı kuyruk üzerinde adım adım ilerler; sonraki adım, önceki adım bitmeden önce kalıcı
  olarak kuyruğa alınır. Böylece iki yazı arasındaki çökme zinciri bozmaz; kesilen adımın sonraki adımları recovery
  sırasında iptal edilir. Her adım kendi sohbetinde ve sabit şablon anlık görüntüsüyle çalışır. Toplu işler de
  `batchId`/`itemIndex` ile aynı deftere bağlanır ve maddeler arasında 2 saniye tempo uygulanır.

## Sonuçlar

Kullanıcı bekleyen işleri görebilir, iptal edebilir ve geçmişi kalıcı olarak inceleyebilir. Süreç ölümü sessiz
kayıp ya da yan etkinin otomatik tekrarı yaratmaz. Yeni veritabanı/WorkManager bağımlılığı gerekmez.
