#!/bin/bash
# Empirically confirm fix A (attempt 2): correct sed for '"*": "ask",'.
set +e
export PATH="$HOME/.opencode/bin:$PATH"
echo "== removing the * rule (correct pattern) =="
sed -i '/"\*": "ask"/d' ~/.config/opencode/opencode.json
cat ~/.config/opencode/opencode.json
echo "== rerun phone task =="
timeout 240 opencode run --format json "Telefonda hesap makinesini ac ve 7 carpi 8 hesapla, sonucu soyle." 2>&1 | tail -30
echo "== done =="
