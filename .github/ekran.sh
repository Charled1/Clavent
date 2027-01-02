#!/usr/bin/env bash
# APK'yı öykünücüye kurar, açar, ana yerleri gezip resim alır. Resimler cikti/resim içine gider.
# Görüntü x86_64; Google'ın API 34 görüntüsü arm64 kitaplıkları çevirerek çalıştırır, yani hız bir şey söylemez.
set -uo pipefail
apk=$(ls cikti/*.apk | head -1)
paket=dev.clavent.yeni
out=cikti/resim; mkdir -p "$out"
sudo chmod 666 /dev/kvm || true
bash "$(dirname "$0")/yer.sh"
sdk="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
mgr="$sdk/cmdline-tools/latest/bin"
img='system-images;android-34;google_apis;x86_64'
export ANDROID_AVD_HOME="$HOME/.android/avd"; mkdir -p "$ANDROID_AVD_HOME"
yes | "$mgr/sdkmanager" emulator platform-tools "$img" > /dev/null
echo no | "$mgr/avdmanager" create avd -n clavent -k "$img" -d pixel_6 --force || { df -h / ; exit 1; }
# Kullanıcı alanı küçük: makinenin diskinde yer az.
sed -i "/^disk.dataPartition.size/d" "$ANDROID_AVD_HOME/clavent.avd/config.ini"; echo "disk.dataPartition.size=3G" >> "$ANDROID_AVD_HOME/clavent.avd/config.ini"
"$sdk/emulator/emulator" -list-avds; ls -l /dev/kvm; free -m | sed -n 2p
"$sdk/emulator/emulator" -avd clavent -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 3072 > cikti/oykunucu.txt 2>&1 &
emu=$!
adb="$sdk/platform-tools/adb"
timeout 240 "$adb" wait-for-device || { cat cikti/oykunucu.txt; exit 1; }
for _ in $(seq 60); do [ "$("$adb" shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 4; done
"$adb" shell getprop ro.product.cpu.abilist
# Yavaş makinede sistemin kendi "yanıt vermiyor" kutusu resimleri örter.
"$adb" shell settings put global hide_error_dialogs 1
"$adb" install -g "$apk" || { kill $emu; exit 1; }
"$adb" shell settings put system system_locales tr-TR || true
"$adb" shell cmd locale set-app-locales $paket --locales tr-TR || true
"$adb" shell cmd uimode night yes || true
sleep 25
resim() { "$adb" exec-out screencap -p > "$out/telefon-$1.png"; }
"$adb" logcat -c
"$adb" shell monkey -p $paket -c android.intent.category.LAUNCHER 1 > /dev/null
sleep 20; resim acilis
"$adb" shell uiautomator dump /sdcard/u.xml > /dev/null && "$adb" shell cat /sdcard/u.xml > cikti/acilis.xml
# Bağlantısı olmayan yerler: ekrandaki yazıya dokunarak gidilir.
dokun() {
  # Yavaş makinede ağaç bazen boş gelir, yeniden sorulur.
  for _ in 1 2 3 4; do "$adb" shell uiautomator dump /sdcard/u.xml > /dev/null 2>&1; "$adb" shell cat /sdcard/u.xml > /tmp/u.xml 2>/dev/null; grep -qF "\"$1\"" /tmp/u.xml && break; sleep 3; done
  at=$(python3 -c '
import re,sys
s=open("/tmp/u.xml",encoding="utf-8").read()
m=[b for t,d,b in re.findall(r"text=\"([^\"]*)\".*?content-desc=\"([^\"]*)\".*?bounds=\"([^\"]*)\"",s) if sys.argv[1] in (t,d)]
x=list(map(int,re.findall(r"\d+",m[-1]))) if m else None
print((x[0]+x[2])//2,(x[1]+x[3])//2) if x else None' "$1")
  case "$at" in [0-9]*) "$adb" shell input tap $at; sleep 4;; *) echo "bulunamadı: $1"; return 1;; esac
}
# BOLUM: hangi denemeler koşsun (gezi, sohbet, uygulama); boşsa hepsi.
bolum() { [ -z "${BOLUM:-}" ] || [[ " $BOLUM " == *" $1 "* ]]; }
if bolum gezi; then
# İlk açılış: kurulumu geç, tanıtım turunu kapat.
dokun "Tanışalım" && resim ilk-1
dokun "Bütçe"; resim ilk-2
dokun "Başla" && resim ilk-3
"$adb" shell am force-stop $paket; "$adb" shell monkey -p $paket -c android.intent.category.LAUNCHER 1 > /dev/null; sleep 12
dokun "Kurulumu biliyorum"; dokun "Turu bitir"; resim ev
for yer in chat today apps social tasks checklists budget memory futures health sports proactive goals opportunity settings; do
  "$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/$yer" $paket > /dev/null 2>&1
  sleep 4; resim "$yer"
done
"$adb" shell am start -W -a android.intent.action.VIEW -d "clavent://open/chat" $paket > /dev/null 2>&1; sleep 3
dokun "Ajanlar" && resim ajanlar
for a in "Yaşam" "İş"; do dokun "$a" && resim "ajanlar-$a"; done
dokun "Kayıt" && resim kayit
fi
. .github/sohbet.sh
"$adb" logcat -d -b crash > cikti/cokme.txt
"$adb" logcat -d | grep -E "AndroidRuntime|dev.clavent|libc    :|Marrow|EGL_|GLES|nativeloader" | tail -600 > cikti/kayit.txt
"$adb" shell pidof $paket && echo "uygulama ayakta" || echo "UYGULAMA KAPANDI"
kill $emu
[ ! -s cikti/cokme.txt ]
