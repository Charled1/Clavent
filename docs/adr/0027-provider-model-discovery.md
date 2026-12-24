# ADR-0027: Sağlayıcı model keşfi ve bağlantı testi

**Durum:** Kabul · **Tarih:** 2026-11-25

## Bağlam

Model servisleri ekranında sağlayıcı modelleri elle virgülle giriliyordu. Mika deneyimindeki gibi bir sağlayıcıyı
eklerken mevcut modellerin çekilmesi ve anahtarın/modelin gerçekten çalıştığının denenmesi gerekiyordu.

## Karar

- OpenAI Chat Completions ve Responses uyumlu sağlayıcılarda `GET {baseUrl}/models`, Anthropic'te aynı `/models`
  uç noktası `x-api-key` ve `anthropic-version` başlıklarıyla sorgulanır.
- Bağlantı testi ilgili API'nin gerçek uç noktasına en fazla 8/16 çıktı token'lık küçük bir istek gönderir.
- Yanıtlar 1 MiB ile sınırlıdır; 15 saniye zaman aşımı, yönlendirme kapalı, yalnız http(s), userinfo reddedilir.
- Model listesi 500 kayda kadar sınırlandırılır, bozuk/tekrarlı/ kontrol karakterli id'ler elenir. Çekilen liste
  `dsh_providers` tercihlerinde sağlayıcı bazında saklanır ve motor kataloğuna uygulanır.
- API anahtarı yalnız Android Keystore'dan okunur; istek gövdesi, yanıt gövdesi veya anahtar loglanmaz.
- Ağ hatası/HTTP/anahtar/geçersiz yanıt kullanıcıya yerelleştirilmiş durum olarak gösterilir.

## Sonuçlar

Kullanıcı model adlarını ezberlemek zorunda kalmaz ve yanlış anahtar/rota kurulumu sohbeti bozmadan görülür.
Yeni ağ kütüphanesi bağımlılığı eklenmez.
