#!/bin/bash
# Reproduce the chat's phone-task turn: see the raw NDJSON (does a "stop" step_finish ever come?).
set +e
export PATH="$HOME/.opencode/bin:$PATH"
export PHONE_MCP_TOKEN="${PHONE_MCP_TOKEN:-$(cat /spike/token.txt 2>/dev/null)}"
echo "== raw run (phone task) =="
timeout 180 opencode run --format json "Telefonda hesap makinesini aç ve 7 carpı 8 hesapla." 2>&1 | head -40
echo "== done =="
