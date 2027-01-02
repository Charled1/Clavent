# ADR-0143: PC'de adresle model ekleme

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) adım 12. ADR-0137'deki TLS sorusunu da kapatır.

## Karar
1. OpenAI biçiminde konuşan her servis, adı ve adresiyle eklenir; listede olması gerekmez. Yerel modeller (Ollama, LM Studio) aynı yoldan gelir.
2. İşi kurulu OpenCode yapar. Servis ona yalnız o çalışma için `OPENCODE_CONFIG_CONTENT` ile verilir; kullanıcının OpenCode ayarına yazılmaz ve o oturumda başka servis görünmez. İzin soruları, kopyalar,
   yarış, ekip ve botlar hiç değişmeden çalışır. Ayrı bir ajan döngüsü yazılmaz.
3. Blood'un denetlenmemiş TLS'i kullanılmaz. Model listesini Windows'un kendi `curl.exe`'si, konuşmayı OpenCode taşır.
4. Şifresiz `http` yalnız bu bilgisayar, ev ağı ve Tailscale numaraları için olur.
5. Anahtar panodan alınır, ekranda gösterilmez. Windows'un DPAPI'si ile kullanıcının hesabına kilitlenip `anahtarlar\<id>` dosyasına yazılır. `curl`e girişinden, OpenCode'a ortam değişkeniyle gider;
   komut satırına, kayda ve hata metnine girmez. Servisin hata metni gösterilmez, yalnız numarası gösterilir. Servis silinince anahtarı da silinir.

## Sonuçlar
- OpenCode kurulu değilse model eklenemez; sayfa bunu söyler.
- Anahtar OpenCode'un ortamında durur. Ajanın çalıştırdığı bir komut onu okuyabilir; komutlar bu yüzden sorulur. Aynı Windows hesabıyla çalışan başka bir program da kilidi açabilir.
- OpenAI biçiminde konuşmayan servis (yalnız Gemini ya da Anthropic biçimi) bu yoldan eklenmez.
