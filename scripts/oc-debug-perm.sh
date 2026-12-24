#!/bin/bash
# Empirically confirm fix A: without the "*" ask rule, v1's default-allow lets MCP phone tools run.
set +e
export PATH="$HOME/.opencode/bin:$PATH"
echo "== current permission block =="
grep -A5 '"permission"' ~/.config/opencode/opencode.json
echo "== removing the * rule =="
sed -i 's/"\*", *"ask",* *//' ~/.config/opencode/opencode.json
grep -A5 '"permission"' ~/.config/opencode/opencode.json
echo "== rerun phone task =="
timeout 180 opencode run --format json "Telefonda hesap makinesini ac ve 7 carpi 8 hesapla, sonucu soyle." 2>&1 | grep -v '^\{' | head -10
timeout 180 opencode run --format json "Telefonda hesap makinesini ac ve 7 carpi 8 hesapla." 2>&1 | tail -25
echo "== done =="
