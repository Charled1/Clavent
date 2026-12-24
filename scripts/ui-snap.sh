#!/usr/bin/env bash
# Screenshot + uiautomator dump + accessibility check of whatever is on the phone right now.
# Usage: scripts/ui-snap.sh <name>   → shots/<name>.png, shots/<name>.xml
set -u
export MSYS_NO_PATHCONV=1
name="${1:?usage: ui-snap.sh <name>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
adb="${ADB:-${ANDROID_HOME:-$HOME/Android/Sdk}/platform-tools/adb}"
mkdir -p "$root/shots"
"$adb" shell input keyevent KEYCODE_WAKEUP </dev/null
sleep "${SNAP_DELAY:-1}"
"$adb" exec-out screencap -p </dev/null > "$root/shots/$name.png"
"$adb" shell uiautomator dump /sdcard/ui.xml </dev/null >/dev/null 2>&1
"$adb" exec-out cat /sdcard/ui.xml </dev/null > "$root/shots/$name.xml"
win() { command -v cygpath >/dev/null && cygpath -w "$1" || echo "$1"; }
uv run --no-project python -I "$(win "$root/scripts/a11y_check.py")" "$(win "$root/shots/$name.xml")" </dev/null
