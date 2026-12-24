#!/bin/bash
# Faz 0 spike, step 1: baseline inside the guest. Runs via scripts/adb-proot.sh.
echo "== claude =="
claude --version 2>&1
echo "== node =="
node --version 2>&1
echo "== npm =="
npm --version 2>&1
echo "== phone-mcp reachability (app must be running) =="
if [ -z "$PHONE_MCP_TOKEN" ]; then echo "TOKEN EMPTY (shared_prefs layout changed?)"; fi
curl -s -m 5 -o /tmp/mcp.out -w 'http=%{http_code}\n' -X POST \
  -H "Authorization: Bearer $PHONE_MCP_TOKEN" -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"spike","version":"0"}}}' \
  http://127.0.0.1:8765/mcp
head -c 400 /tmp/mcp.out 2>/dev/null; echo
echo "== done =="
