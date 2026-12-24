# engine — the embedded dsh engine bundle

The JS side of the embedded engine (ADR-0023): DeepSeek Harness (dsh) driven through its
SDK JSON-RPC from the app's `:engine` service, with the app's phone-mcp tools as its phone
capabilities. Built from DSH-Android (`jackwener/DSH-Android`, Apache-2.0, pinned commit
`DSH_REF` 69ebd40 / v0.3.11) — the same proven packaging, minus the DSH capability bridge
(`plugin-device`) and the extension market (`plugin-extensions`): the phone side here is the
app's own Kotlin tools, already gated by its PolicyEngine.

## Layout

| Path | What |
|---|---|
| `package.json` / `package-lock.json` | the npm project whose `npm ci` installs the exact dsh tree (dsh `0.3.0-rc.2`) |
| `packages/bundle-android/` | the `android` profile layer (cordis.patch.yml), the engine entry (`main.mjs`) and the AT_SECURE/TZ environment preload |
| `packages/plugin-guard/` | the policy floor: hardline shell base, approvals (every ask goes to the app **with the tool's arguments** — js patch 90 — and nothing auto-allows in-engine — js patch 91), the phone context system-prompt section |
| `packages/plugin-mode/` | session modes (`android/session/mode`): per-conversation tool visibility |
| `packages/plugin-account/` | DeepSeek account login (loopback OAuth) on the SDK channel |
| `packages/llm-service-lite/` | third-party models: OpenAI-compatible chat completions, Anthropic Messages, OpenAI Responses — API keys only, no subscription OAuth anywhere (the pi-ai provider SDKs are pruned from the tree) |
| `patches/` | the dsh patches (01–22 from DSH-Android) |
| `scripts/build-engine.mjs` | the build: npm ci → our packages → sharp wasm closure → patches → prune → verify → deterministic zip (Node port of DSH's build-engine.sh; Windows needs no bash/patch.exe/python) |
| `scripts/make-zip.mjs` | deterministic zip (port of make-zip.py) |
| `scripts/apply-unified.mjs` | a focused unified-diff applier (GNU `patch -p1` equivalent) |
| `scripts/fetch-locked.mjs`, `scripts/unreachable.mjs` | from DSH-Android; fetch-locked runs npm/tar through Node itself |
| `test/` | `node --test engine/test/` — the approval contract (arguments carried, nothing auto-allowed, hardline in front, prompt marks untrusted content) |

## Build and test

```
node engine/scripts/build-engine.mjs --out app/src/main/assets   # engine.zip + engine.sha256 + engine-version.txt
node --test engine/test/                                         # the JS approval-contract tests
```

`./gradlew :app:buildDshEngine` runs the same build (and `preBuild` depends on it), with
Gradle up-to-date checks on the whole `engine/` input tree. The output lands in
`app/src/main/assets/` (gitignored, like every downloaded runtime piece).

The patch inventory and upgrade decisions are in [ADR-0074](../docs/adr/0074-dsh-0-3-0-upgrade.md). For source attribution, see
`third_party/dsh-android/README.md` and the root `NOTICE`.
