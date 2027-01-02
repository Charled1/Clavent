# ADR-0145: PC'de ekipler

Tarih: 2027-01-02 · Durum: kabul. [PLAN-PC.md](../../PLAN-PC.md) bölüm 9, adım 13.

## Karar
1. Ekip bir veridir: parçalar, her parçanın işi, ajanı ve hangi parçalardan beslendiği. Yedi hazır ekip koddan gelir; kullanıcının değiştirdiği ve kurduğu ekipler `ekipler.json` içindedir.
   Hazır ekip kendiliğinden iş başlatmaz.
2. Parçalar kendi klasöründe çalışır: `ekipler/<iş>/<parça>/`. Beslendiği parçaların dosyaları `gelen/<parça>/` altına **kopyalanır**. Bir parça ötekinin dosyasını değiştiremez ve kullanıcının
   klasörüne ekip dosyası yazılmaz. Kod ekibi bunun dışındadır, 6. adımdaki ayrı git kopyalarını kullanır.
3. Her çıktının yanında kayıt durur: parça, ajan, model, girdinin parmak izi. Girdi, iş ve ajan aynıysa parça yeniden çalışmaz. "Yeniden yaptır" yalnız o parçayı ve ondan beslenenleri çalıştırır.
4. Parça düşerse ötekiler korunur. Birleştiren parça eldekiyle sürer ve neyin eksik olduğu ona yazıyla söylenir, raporda eksik görünür.
5. Ekip araştırmasında web araması kart sormaz, çünkü yalnız okur. Dosya ve komut kuralları aynı kalır.
6. Kurulu olmayan ajan ya da eksik Google anahtarı iş başlamadan gösterilir. İş başka ajana sessizce kaydırılmaz.
7. Dakikalarca ses vermeyen parça için "N dakikadır ses yok" yazılır. Parça kendiliğinden öldürülmez, durdurmak kullanıcının kararıdır.

## Ölçüm
Araştırma ekibi gerçek programlarla denendi: Claude Haiku, Codex ve OpenCode (`glm-5.3-flash`) aynı soruya baktı, Haiku karşılaştırdı.

| Deneme | Sonuç | Süre |
|---|---|---|
| Üçü de sağlam | Dört parça bitti; rapor ayrılan yerleri kaynak adresleriyle gösterdi | 294 sn |
| İkinci parça bilerek bozuk | Öteki ikisi kaldı, rapor yazıldı ve eksik kaynağı söyledi | 251 sn |

OpenCode'un ücretsiz bir modeli 400 saniye hiç ses vermedi; 7. karar bundan çıktı. OpenCode kendi araç çıktısını sakladığı dosyayı okumak isteyince durduruluyordu; yalnız o klasördeki dosyalara okuma izni verildi.

## Denenmedi
Oyun ekibi sahte ajanlarla baştan sona koştu. Uygulama tanıtımı, eğitim sunumu ve gece nöbeti gerçek ajanla koşmadı. Video ekibinin ses, müzik ve birleştirme parçaları 14. adımındır.
