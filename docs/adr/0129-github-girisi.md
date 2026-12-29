# ADR-0129: Tarayıcıdan GitHub girişi

- Durum: Öneri, 2026-12-29. Gerçek hesapla ve telefonda doğrulanmalı.
- İlgili: ADR-0030 (remote MCP), ADR-0067 (API kasası), ADR-0127 (giriş gerçek tarayıcıda).

## Bağlam

GitHub'ın MCP sunucusunu bağlamak için kullanıcı elle kişisel erişim anahtarı (PAT) üretip yapıştırıyordu. İstenen, tarayıcıdan "GitHub ile giriş".

## Karar

1. **OAuth 2.0 Device Flow.** Uygulama kısa bir kod gösterir, kullanıcı onu tarayıcıda `github.com/login/device` sayfasına yazar. Parola uygulamaya girmez, uygulama sırrı (client secret) gerekmez.
2. **`client_id` tek yerde durur:** `GithubApp.CLIENT_ID` (`apivault`). Gizli değildir. Boşsa sayfa girişin henüz açık olmadığını söyler ve düğme göstermez. Client secret hiçbir zaman eklenmez.
3. **Kapsam `repo read:user`.**
4. **Bekleme GitHub'ın dediği gibidir:** `interval` kadar; `slow_down` gelince en az 5 saniye daha ve bildirilen yeni aralık; bağlantı koparsa da yavaşlayarak sürer; kodun süresi dolunca biter.
5. **Süreli token yenilenir.** GitHub yeni OAuth App'lerde "Expire user access tokens" seçeneğini açık getirir: token 8 saat yaşar. Yenileme motor başlarken, bitmesine 30 dakikadan az kala yapılır. Seçenek kapatılırsa token süresizdir, aynı kod çalışır.
6. **Token `SecretStore`'da `oauth.github` adıyla durur** (Keystore, ADR-0067'nin kullandığı depo). `api_key.github` olmadı: o alandaki anahtar, aynı kimlikli servis tanımının adresine gönderilir ve ajan "github" kimlikli bir servis önerebilir.
7. **MCP kaydı token değil ad taşır:** `"auth": "vault:github"`. Ad yalnız `https://api.githubcopilot.com` için çözülür. Token, sunucu anahtarlarının var olan yolundan geçer: motor başlarken ortam değişkeni (`DSH_MCP_GITHUB_AUTHORIZATION`), motor yamasında yalnız değişkenin adı.
8. **Ajanın kullanması ayrı bir anahtardır** ve kapalı gelir. Açılınca GitHub'ın sunucusu eklenir; kapatılınca kalkar, kullanıcının daha önce elle verdiği anahtar varsa ona dönülür.
9. **Yedeğe girmez,** sırların da alındığı yedeğe bile: iki telefonda yaşayan token'ın yenilenmesi ötekini düşürür.

## Seçilmeyenler

- **Geri dönüş adresli web akışı:** client secret ister; herkese açık bir APK'da sır olmaz.
- **GitHub App:** izinleri daha dardır ama kullanıcının onu ayrıca hesabına ya da kuruluşuna kurması gerekir. `repo` geniş bulunursa yeniden düşünülmeli.

## Sonuçlar

- `repo` bütün depoları, gizli olanları da, okuyup yazmayı kapsar; OAuth App'lerde gizli depolara ulaşan daha dar bir izin yoktur (`public_repo` yalnız herkese açık depoları kapsar).
- Çıkış token'ı telefondan siler, GitHub'daki izni kaldırmaz: onu kaldıran çağrı client secret ister. Sırsız `credentials/revoke` ucu sızmış anahtarlar içindir ve sahibine uyarı gönderir, her çıkışta kullanılmadı. Sayfa GitHub'ın izin sayfasına götürür.
- Çalışan motor başlarken aldığı token'ı kullanır; token o sırada biterse GitHub araçları motorun sonraki başlangıcına kadar çalışmaz.
- Bazı kuruluşlar OAuth App'leri onaylayana dek engeller; onların depoları o zamana kadar görünmez.

## Doğrulama

- Birim testleri: bekleme, `slow_down`, süresi dolan ve reddedilen kod, kopan bağlantı, yenileme, geri alınan izin; token'ın dosyada, motor yamasında ve metin biçiminde bulunmaması; adresin değişmesi.
- **Doğrulanmalı:** gerçek `client_id` ile giriş, 8 saat sonra yenileme, GitHub'ın MCP sunucusunun bu token'ı kabul etmesi, telefonda tarayıcıya gidip dönme.
