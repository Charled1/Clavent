#!/usr/bin/env bash
# Moves the test build to a "new install" on an emulator: fill, back up, clear all data and keys, restore, look.
# Usage: scripts/backup-move-check.sh emulator-5554 [package to fill in]   (never a real phone: the test data is cleared)
# With another package (dev.claudephone.forge, its APKs installed beside) the backup crosses the rename (ADR-0110).
set -euo pipefail
export MSYS_NO_PATHCONV=1
device="${1:?emulator id}"
case "$device" in emulator-*) ;; *) echo "only an emulator" >&2; exit 2 ;; esac
app=dev.clavent.forge
from="${2:-$app}"
adb="${ANDROID_HOME:?}/platform-tools/adb"
copy="$(mktemp)"; trap 'rm -f "$copy"' EXIT
phase() {
  out="$("$adb" -s "$device" shell am instrument -w -e phase "$1" -e class "${2%.forge}.backup.BackupMoveInstrumentedTest#$1" "$2.test/androidx.test.runner.AndroidJUnitRunner" < /dev/null)"
  grep -q '^OK (1 test)' <<< "$out" || { echo "$1 failed"; head -c 2500 <<< "$out"; exit 1; }
  echo "$1 ok"
}
sum_on_device() { "$adb" -s "$device" shell run-as "$1" sha256sum files/move.bak < /dev/null | cut -c1-64; }
phase fill "$from"
sum="$(sum_on_device "$from")"
"$adb" -s "$device" exec-out run-as "$from" cat files/move.bak < /dev/null > "$copy"
"$adb" -s "$device" shell pm clear "$app" < /dev/null
# Not through stdin: on Windows that changes the bytes.
"$adb" -s "$device" push "$(cygpath -m "$copy" 2>/dev/null || echo "$copy")" /data/local/tmp/move.bak > /dev/null
"$adb" -s "$device" shell "chmod 644 /data/local/tmp/move.bak; run-as $app sh -c 'mkdir -p files; cat /data/local/tmp/move.bak > files/move.bak'; rm /data/local/tmp/move.bak" < /dev/null
[ "$sum" = "$(sum_on_device "$app")" ] || { echo "the copy changed on the way" >&2; exit 1; }
phase restore "$app"
phase look "$app"
