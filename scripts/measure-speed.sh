#!/usr/bin/env bash
# Measures cold starts of the installed release build: bash scripts/measure-speed.sh <serial> [runs] [label]
# Each run ends the app and opens it again. On a phone that somebody uses, ask first: it stops running tasks.
set -euo pipefail
export MSYS_NO_PATHCONV=1
S=$1; N=${2:-10}; LABEL=${3:-run}; P=dev.clavent
ADB=${ADB:-$HOME/Android/Sdk/platform-tools/adb.exe}
sh_() { timeout 60 "$ADB" -s "$S" shell "$@" </dev/null | tr -d '\r'; }
version=$(sh_ dumpsys package $P | sed -n 's/.*versionName=//p' | head -1)
shown=(); full=()
for _ in $(seq "$N"); do
    sh_ am force-stop $P
    sleep 2
    sh_ logcat -c
    # Displayed: the first frame since the process was asked for. Fully drawn: the app's own mark (ADR-0070).
    shown+=("$(sh_ am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $P/.MainActivity | sed -n 's/^TotalTime: //p')")
    sleep 3
    f=$(sh_ logcat -d -s ActivityTaskManager:I | sed -n 's/.*Fully drawn dev.clavent[^+]*+\(.*\)ms.*/\1/p' | tail -1)
    [[ $f == *s* ]] && f=$((10#${f%%s*} * 1000 + 10#${f##*s}))
    full+=("${f:-0}")
done
middle() { printf '%s\n' "$@" | sort -n | sed -n "$(((N + 1) / 2))p"; }
echo "$LABEL $version | first frame: ${shown[*]} -> median $(middle "${shown[@]}") ms | fully drawn: ${full[*]} -> median $(middle "${full[@]}") ms"
