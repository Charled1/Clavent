#!/usr/bin/env bash
# Measures starts of the installed release build: bash scripts/measure-speed.sh <serial> [runs] [label]
# Each run stops the app and opens it at once, so that it is cold: the phone starts the process again by itself within a second.
# On a phone that somebody uses, ask first: running tasks end, and the accessibility service is gone for about ten seconds.
set -euo pipefail
export MSYS_NO_PATHCONV=1
S=$1; N=${2:-7}; LABEL=${3:-run}; P=dev.clavent
ADB=${ADB:-$HOME/Android/Sdk/platform-tools/adb.exe}
sh_() { timeout 60 "$ADB" -s "$S" shell "$1" </dev/null | tr -d '\r'; }
OPEN="am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $P/.MainActivity"
access() { sh_ "settings get secure enabled_accessibility_services" | grep -c "$P" || true; }
before=$(access)
echo "$LABEL $(sh_ "dumpsys package $P" | sed -n 's/^ *versionName=//p' | head -1)"
runs=""
for _ in $(seq "$N"); do
    # stop-app, not force-stop: that one also cancels the alarms of tasks and medicines.
    out=$(sh_ "input keyevent HOME; sleep 1; logcat -c; am stop-app $P; $OPEN; sleep 5; logcat -d -s ActivityTaskManager:I | grep 'Fully drawn'; sleep 4")
    state=$(sed -n 's/^LaunchState: //p' <<<"$out"); first=$(sed -n 's/^TotalTime: //p' <<<"$out")
    full=$(sed -n 's/.*Fully drawn.*+\([0-9ms]*\)$/\1/p' <<<"$out" | tail -1 | sed 's/ms$//')
    [[ $full == *s* ]] && full=$((10#${full%%s*} * 1000 + 10#${full##*s}))
    echo "  $state first=$first full=${full:-?}"
    # Often reported as WARM, because the system has already started the process again. The process is new all the same, so each run counts.
    [ -n "$first" ] && runs+="$first ${full:-0}"$'\n'
done
middle() { printf %s "$runs" | cut -d' ' -f"$1" | sort -n | awk '{a[NR]=$1} END {print a[int((NR+1)/2)]}'; }
echo "  median first frame $(middle 1) ms, fully drawn $(middle 2) ms"
echo "  accessibility before=$before after=$(access)"
