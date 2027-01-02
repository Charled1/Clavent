# ADR-0150: Penceresiz çalışma ve denetim sayfası

Tarih: 2027-01-02 · Durum: kabul edildi. PLAN-PC adım 16.

## Bağlam
Pencere kapanınca işler de bitiyordu; soru ya da biten iş, bakılmıyorsa görülmüyordu. Bir şey çalışmayınca da eksik olanı
(giriş, internet, yer, program) kullanıcı kendisi arıyordu.

## Karar
1. Pencere kapanınca Clavent saatin yanında çalışmaya devam eder; tamamen kapatmak simgenin menüsündedir. Ayardan değişir.
2. Windows ile başlama kapalı gelir. Açılırsa yalnız bu kullanıcının kaydına yazılır ve pencere gösterilmez.
3. Soru, biten ve yarım kalan iş bir kez haber verilir. Pencereye bakan kullanıcıya ayrıca söylenmez.
4. İş sürerken bilgisayar kendiliğinden uyumaz. Saatli bot için uyanık tutmak ayrı bir seçimdir.
5. Uykudan dönünce programların sessizlik sayacı baştan başlar; uyku, takılma sayılmaz.
6. Ayarlar'da "Denetim": programların sürümü ve girişi, git, GitHub programı, FFmpeg, internet, boş yer. Düzeltilebilen
   satırın düğmesi yanındadır. İnternet, sürümlere zaten bakılan adrese sorularak anlaşılır; yeni bir yere bağlanılmaz.
7. Kopyalanan raporda kişi, klasör ve bilgisayar adı yoktur.
8. Giriş iş sırasında düşerse program yeniden sorulur ve "Giriş yap" düğmesi çıkar. 2 GB'tan az yer kalınca menüde yazar.
9. Son 7 günün özeti programların kendi bildirdiği sayılardır. Planda ne kadar kaldığını bilmeyiz, öyleymiş gibi göstermeyiz.

## Denendi
Kurallar sınamayla (`keep_tests`, `health_tests`), Denetim sayfası gerçek pencerede, kurulu gerçek programlarla denendi.
Denenmedi: simge, menüsü ve bildirimler gözle; gerçek uyku, internet kesilmesi ve dolu disk; 8 saat açık kalma.
