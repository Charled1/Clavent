# ADR-0118: Kahve ısmarla

Durum: kabul (kullanıcı 2026-12-24)

## Bağlam
Uygulama GPL-3.0 ile herkese açık yayımlanacak ve ücretsiz. Kullanıcı gönüllü destek istedi. Anahtarlı abonelik fikri
bırakıldı: Dodo karşılığı ürün olmayan ödemeyi kabul etmiyor. Buy Me a Coffee hesabı açıldı.

## Karar
1. Ödeme yalnız tarayıcıda, `https://buymeacoffee.com/claventoffh` sayfasında yapılır. Uygulamada ödeme SDK'sı, WebView, kimlik
   ya da takip yok; kimin ödediğini uygulama bilmez.
2. Hakkında › Kahve ısmarla: sayfayı açan düğme ve "Destekledim".
3. Haftalık kart yalnız boş sohbette, tur bittikten ve ilk haftadan sonra görünür. Bildirim gönderilmez; "Sonra" onu bir hafta
   erteler. "Destekledim" teşekkür mesajındaki kodu ister ve kartı temelli kapatır (kullanıcı kararı). Kod herkes için aynıdır,
   paylaşılabilir; ödeme kanıtı değil küçük bir engeldir. Kaynakta yalnız SHA-256'sı durur, kod depoya yazılmaz.
4. Hiçbir özellik desteğe bağlanmaz.
5. Bağlantı kodda sabittir; model ya da dış içerik değiştiremez. Ajanın para gönderen bir aracı yoktur.

## Sonuç
Yeni bağımlılık yok. Çatallar `Coffee.URL` sabitini değiştirir.
