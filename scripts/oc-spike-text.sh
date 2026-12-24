#!/bin/bash
# Faz 0 spike, step 3: capture the text-reply event shape (no tools needed).
set +e
export PATH="$HOME/.opencode/bin:$PATH"
echo "== text-only run =="
timeout 120 opencode run --format json "Tek c??mleyle kendini tan??t." 2>&1 | grep -v 'permission requested' | head -40
echo "== session list =="
timeout 30 opencode session list 2>&1 | head -12
echo "== done =="
