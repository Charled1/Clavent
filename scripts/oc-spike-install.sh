#!/bin/bash
# Faz 0 spike, step 2: install OpenCode (v1) inside the guest, capture version/auth/mcp facts.
set +e
export PATH="$HOME/.local/bin:$HOME/.opencode/bin:$PATH"

echo "== install (official script) =="
if command -v opencode >/dev/null 2>&1; then
  echo "opencode already installed: $(command -v opencode)"
else
  curl -fsSL https://opencode.ai/install | bash 2>&1 | tail -25
fi
echo "== where =="
which opencode; ls -la ~/.local/bin/opencode ~/.opencode/bin 2>/dev/null | head -5
echo "== version =="
opencode --version 2>&1
V=$(opencode --version 2>/dev/null)
echo "== auth list (json) =="
opencode auth list --format json 2>&1
echo "== write mcp config =="
mkdir -p ~/.config/opencode
case "$V" in
  2*|3*)
    # OpenCode 2: servers live under mcp.servers, local tools denied (izin modeli A, PLAN ??11).
    cat > ~/.config/opencode/opencode.json <<'EOF'
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "servers": {
      "phone": {
        "type": "remote",
        "url": "http://127.0.0.1:8765/mcp",
        "disabled": false,
        "oauth": false,
        "headers": { "Authorization": "Bearer {env:PHONE_MCP_TOKEN}" }
      }
    }
  },
  "permission": {
    "*": "ask",
    "edit": "deny",
    "bash": "deny",
    "webfetch": "deny",
    "mcp__phone__*": "allow"
  }
}
EOF
    ;;
  *)
    # OpenCode 1: servers directly under mcp.
    cat > ~/.config/opencode/opencode.json <<'EOF'
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "phone": {
      "type": "remote",
      "url": "http://127.0.0.1:8765/mcp",
      "enabled": true,
      "oauth": false,
      "headers": { "Authorization": "Bearer {env:PHONE_MCP_TOKEN}" }
    }
  },
  "permission": {
    "*": "ask",
    "edit": "deny",
    "bash": "deny",
    "webfetch": "deny"
  }
}
EOF
    ;;
esac
echo "--- config written ---"
cat ~/.config/opencode/opencode.json
echo "== mcp list (if the subcommand exists) =="
opencode mcp list 2>&1 | head -10
echo "== headless run format (expected: auth error) =="
timeout 90 opencode run --format json "selam" 2>&1 | head -30
echo "== done =="
