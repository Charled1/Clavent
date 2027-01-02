# ekran.sh içinden çağrılır (source): sahte modele bağlanıp yeni motorla sohbet, izin kartı, terminal ve sahnedeki ajanları dener.
# Google'ın öykünücü görüntüsü root verir; ayarlar dosyadan yazılır, hiçbir gerçek anahtar yoktur.
python3 .github/sahte_model.py cikti/istekler.txt arastirmaci,yazar > cikti/sahte.txt 2>&1 &
sahte=$!
# root adbd'yi yeniden başlatır, köprü ondan sonra kurulur.
"$adb" root; sleep 3; "$adb" wait-for-device
"$adb" reverse tcp:8099 tcp:8099
"$adb" shell am force-stop $paket
pd=/data/data/$paket/shared_prefs; mkdir -p /tmp/pr
"$adb" pull $pd/settings.xml /tmp/pr/settings.xml; "$adb" pull $pd/dsh_providers.xml /tmp/pr/dsh_providers.xml
python3 - <<'P'
import json, os, xml.etree.ElementTree as E
def put(f, **kv):
    p = "/tmp/pr/" + f
    t = E.parse(p).getroot() if os.path.exists(p) else E.Element("map")
    for k, v in kv.items():
        for old in [n for n in t if n.get("name") == k]: t.remove(old)
        if isinstance(v, bool): E.SubElement(t, "boolean", name=k, value=str(v).lower())
        else: E.SubElement(t, "string", name=k).text = v
    E.ElementTree(t).write(p, encoding="utf-8", xml_declaration=True)
put("settings.xml", dshProvider="google", dshModel="gemini-3.8-flash", setupWizardDone=True, setupFirstRunChecked=True, tourDone=True)
put("dsh_providers.xml", custom=json.dumps([dict(id="google", displayName="Deneme", baseUrl="http://127.0.0.1:8099/v1", api="openai-chat-completions", models=["gemini-3.8-flash", "gemini-3.6-flash"], requiresKey=False)]))
P
sahip=$("$adb" shell stat -c %u:%g /data/data/$paket | tr -d '\r')
"$adb" shell mkdir -p $pd
for f in settings dsh_providers; do "$adb" push /tmp/pr/$f.xml $pd/$f.xml; done
"$adb" shell chown -R $sahip $pd; "$adb" shell chmod 771 $pd; "$adb" shell chmod 660 $pd/*.xml; "$adb" shell restorecon -R $pd
"$adb" shell monkey -p $paket -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 15; resim s0-ev
yaz() { # söz: yazı alanına dokunur, yazar, gönderir
  dokun "Yaz ya da konuş" || "$adb" shell input tap 480 1990
  sleep 2; "$adb" shell input text "$1"; sleep 2; dokun "Gönder"
}
if bolum sohbet; then
yaz merhaba; sleep 12; resim s1-merhaba
# Alan kartı: cevabın altında durur, dokununca alan açılır.
yaz butce; sleep 10; resim s1b-alan-karti
dokun "Bütçe" && sleep 4 && resim s1c-karttan-butce
"$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/chat" $paket > /dev/null 2>&1; sleep 4; resim s1d-ev
# Ev'den yazılan aynı sohbette sürer; yoğun model yeniden sorulur, sonra kardeşi cevap verir.
yaz yogun; sleep 5; resim s1e-yogun; sleep 18; resim s1f-oteki-model
yaz terminal; sleep 6; resim s2-kart
dokun "Yap"; sleep 8; resim s3-terminal
yaz ekip; sleep 6; resim s4-sahne; sleep 6; resim s5-sahne; sleep 25; resim s6-rapor
"$adb" shell input keyevent BACK; sleep 2; "$adb" shell input keyevent BACK; sleep 2; dokun "Kayıt" && sleep 3 && resim s7-kayit
# Durdur: önce kendi dönen sohbet, sonra dönen bir ajan. Basıldıktan sonra modele istek gitmemeli.
"$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/chat" $paket > /dev/null 2>&1; sleep 4
say() { wc -l < cikti/istekler.txt; }
for soz in tekrar dongu; do
  basta=$(say); yaz $soz; yer=$at; sleep 20; resim t-$soz; once=$(say)
  # Durdur, Gönder'in yerine gelir; ekran hep oynarken ağaç okunamazsa oraya dokunulur.
  dokun "Durdur" || "$adb" shell input tap $yer
  sleep 3; durunca=$(say); sleep 12; sonra=$(say); resim t-$soz-durdu
  echo "$soz: durdurmadan önce $once, durunca $durunca, 12 saniye sonra $sonra istek; $([ "$durunca" = "$sonra" ] && [ $((once - basta)) -gt 12 ] && echo GECTI || echo KALDI)" | tee -a cikti/durdur.txt
done
dokun "Kayıt" && sleep 3 && resim t-kayit
"$adb" shell ls -la /data/data/$paket/files/beyin /data/data/$paket/files/beyin-sohbet > cikti/beyin.txt 2>&1
"$adb" shell "cat /data/data/$paket/files/logs/diag.log | tail -150" > cikti/gunluk.txt
"$adb" shell "cd /data/data/$paket/files/logs && ls -la && for f in \$(ls | grep -v diag); do echo \"== \$f\"; tail -c 6000 \$f; done" > cikti/motor.txt 2>&1
"$adb" logcat -d | grep -iE "nativeloader.*(beyin|brain|terminal)|linker|clavent_" | tail -40 >> cikti/gunluk.txt
"$adb" shell ps -A | grep -i clavent
cat cikti/istekler.txt

fi

if bolum dosya; then
# Resim, video, PDF, Word ve metin: hepsi yeni motordan modele gider mi. Örnekler burada üretilir.
python3 .github/ornek_dosya.py /tmp/dosya
up=/data/data/$paket/files/home/uploads; "$adb" shell mkdir -p $up /sdcard/Pictures /sdcard/Download
"$adb" shell screenrecord --time-limit 4 --size 720x1600 /sdcard/Pictures/kisa.mp4 & sleep 1; "$adb" shell "for i in 1 2 3; do input swipe 500 1500 500 700 400; input swipe 500 700 500 1500 400; done"; sleep 6
"$adb" shell cp /sdcard/Pictures/kisa.mp4 $up/kisa.mp4; "$adb" push /tmp/dosya/. $up/ > /dev/null; "$adb" push /tmp/dosya/. /sdcard/Download/ > /dev/null
"$adb" exec-out screencap -p > /tmp/dosya/ekran.png; "$adb" push /tmp/dosya/ekran.png /sdcard/Pictures/ekran.png > /dev/null; "$adb" push /tmp/dosya/ekran.png $up/ekran.png > /dev/null
"$adb" shell chown -R $sahip /data/data/$paket/files/home; "$adb" shell chmod -R u+rwX $up; "$adb" shell restorecon -R $up
for f in ekran.png kisa.mp4; do "$adb" shell content call --method scan_file --uri content://media --arg /storage/emulated/0/Pictures/$f > /dev/null 2>&1; done
"$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/chat" $paket > /dev/null 2>&1; sleep 4
for f in ekran.png kisa.mp4 iki-sayfa.pdf liste.docx not.txt kapali.bin; do
  dokun "Yaz ya da konuş" || "$adb" shell input tap 480 1990
  sleep 1; "$adb" shell input text "'[Ek: uploads/$f]'"; sleep 2; dokun "Gönder"; sleep 9
done
resim d1-dosyalar
# Seçiciden birkaç tane birden.
dokun "Daha fazla"; sleep 2; resim d2-arti; { dokun "Foto, video" || dokun "Fotoğraf ve video"; }; sleep 5; resim d3-secici
"$adb" shell input tap 180 820; sleep 1; "$adb" shell input tap 540 820; sleep 2; resim d4-secildi
for t in "Ekle (2)" "Add (2)" "Ekle" "Add"; do dokun "$t" && break; done; sleep 5; resim d5-taslak
dokun "Yaz ya da konuş"; "$adb" shell input text ikisine-bak; sleep 1; resim d6-taslak; dokun "Gönder"; sleep 10; resim d7-birlikte
"$adb" shell ls -la $up /data/data/$paket/files/beyin-sohbet > cikti/dosya.txt 2>&1
# Uygulamanın açamadığı bir tür dosya seçiciden: taslakta uyarı görünür.
dokun "Daha fazla"; sleep 1; dokun "Dosyalar"; sleep 5; resim d8-dosya-secici; dokun "kapali.bin" || dokun "liste.docx"; sleep 5; resim d9-uyari
# Hesaplar: X sayfasında geliştirici alanı yok.
"$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/social" $paket > /dev/null 2>&1; sleep 4; dokun "X"; sleep 3; resim d10-hesap; dokun "X"; sleep 3; resim d11-x
grep dosyalar cikti/istekler.txt | tail -8
fi

if bolum uygulama; then
# Mini uygulama ve Marrow oyunu: örnekler kurulmuş gibi yerine konur.
ap=/data/data/$paket/files/apps
for m in "su Su_sayacı droplet" "yakala Yakala ball"; do
  set -- $m; d=/tmp/ap/$1; mkdir -p $d; cp native/beyin/mini/ornek/$1.mini $d/app.mini; echo '{}' > $d/kv.json
  printf '{"id":"%s","name":"%s","version":"1.0.0","icon":"%s"}' "$1" "${2//_/ }" "$3" > $d/manifest.json
done
"$adb" shell mkdir -p $ap; "$adb" push /tmp/ap/. $ap/; "$adb" shell chown -R $sahip $ap; "$adb" shell chmod -R u+rwX $ap; "$adb" shell restorecon -R $ap
git_() { "$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/$1" $paket > /dev/null 2>&1; sleep 5; }
git_ apps; resim m0-liste; dokun "Su sayacı"; sleep 3; resim m1-su
"$adb" shell input keyevent BACK; sleep 2; git_ apps; dokun "Yakala"; sleep 6; resim m2-oyun; sleep 4; resim m3-oyun
"$adb" shell ps -A | grep -i clavent
"$adb" shell input keyevent BACK; sleep 3
"$adb" shell cat $ap/yakala/log.txt > cikti/oyun.txt 2>&1
"$adb" logcat -d -s Marrow >> cikti/oyun.txt

# Öteki uygulamalardan: metin seçince ve paylaşınca.
"$adb" shell am start -W -a android.intent.action.PROCESS_TEXT -t text/plain --es android.intent.extra.PROCESS_TEXT "deneme" $paket/dev.clavent.capture.SaveSelectionActivity > /dev/null; sleep 4; resim p1-kaydet
"$adb" shell input keyevent BACK; sleep 1
"$adb" shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "deneme" $paket > /dev/null 2>&1; sleep 4; resim p2-paylas
"$adb" shell input keyevent BACK; sleep 1
git_ chat; dokun "Menü"; dokun "Sesli sohbet"; sleep 5; resim v1-sesli
fi
kill $sahte
