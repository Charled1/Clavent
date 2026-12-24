# ADR-0089 · İşlem boyunca gözlenen fiyatlar ve sonuç ölçümleri

20 Aralık 2026

## Örneklem

Dersler ekranı kurulum ve hesap bilgisi bulunan en son kapanışı esas alır.
Ajanın futures_lessons aracı sembol ve kurulum filtresinden sonra her işlem türü ve yön için aynı işlemi yapar.
Hesap, tür, sanal portföy, sembol, yön, kurulum, deney ve kapının engelleme durumu eşleşir.
Açık, mutabakatı belirsiz, gelecekte kapanan veya net sonucu eksik işlemler dışarıda kalır.
Aynı öneri tek karar sayılır. Küçük örneklem sınırı 30 karardır.

## Ölçüm

MAE ve MFE girişten itibaren ters ve olumlu yönde görülen en büyük brüt fiyat mesafeleridir.
Birim, ilk parasal riskin başlangıç miktarına bölümüdür. Sanal işlemin ilk stopu değişmeden önce
giriş ile stop mesafesi de kullanılabilir. Sanal açılış mumunda yalnız güncel kapanış, çıkış mumunda
yalnız tetik seviyesi kullanılır. Gerçek işlemlerde hesap eşitlemesindeki işaret fiyatı ve uygulamanın
aldığı satış veya alış dolumları kullanılır. Borsa gelirlerinden türetilen kapanış fiyatı kullanılmaz.
Örnekler arasındaki uçlar kaçabilir. Eski kayıtlarda eksik ölçümler sıfır sayılmaz.

Diğer ölçümler net R üzerinden hesaplanır. Bayes oranı Beta(1,1) önseliyle pozitif sonuç olasılığının
ortalamasıdır. Sıfır sonuç kazanç sayılmaz. ES95 en kötü %5 içindeki ortalama kayıptır. Sınırdaki
işlem oransal ağırlık alır ve sonuç en az sıfırdır. Sortino işlem başınadır, hedef sıfırdır ve aşağı
sapmanın paydasında tüm işlemler vardır. Kâr faktörü pozitif R toplamının negatif R toplamının
mutlak değerine oranıdır. Tanımsız oranlar boş kalır.

Çeyrek Kelly için en az 30 karar, en az bir kazanç ve bir kayıp gerekir. Örneklemde ortalama
log(1 + fR) değerini en yükseğe çıkaran, 0 ile 1 arasında ve her işlemde sermayeyi pozitif tutan
f değerinin dörtte biri raporlanır. Emir kapısı bu değeri kullanmaz.
En az 10 ölçüm varsa MFE medyanı, en az 10 ölçülmüş kazanan varsa kazananların MAE 90. yüzdeliği
laboratuvar hipotezi olarak sunulur. Bu ölçüler açık emirleri ve risk ayarlarını değiştirmez.
