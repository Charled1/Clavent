# DSH-Android (vendored pieces)

- Source: https://github.com/jackwener/DSH-Android, license Apache-2.0
- `DSH_REF`: `283a6eafeba171f744951c0d4f3182e47f8f197f`
- Release asset: `native-node24.22.1-c5b68634a6` (tag derived by `native/prebuilt.sh key` at DSH_REF, LF-normalised sources),
  sha256 `0296ea617f56333bde16bf152806ac624605dd18142fb92b94f7f196723cde76`, pinned in `app/build.gradle.kts`.

`:app:fetchDshNative` downloads and verifies the tarball and extracts `arm64-v8a/*.so` into `app/src/main/jniLibs/arm64-v8a/`
(git-ignored, like the proot libs). Contents: libnode, libdshengine, libdshnode, libc++_shared, librg, libdsh_flock, libdsh_pty.

Vendored source: `app/src/main/java/io/github/jackwener/dsh/engine/NodeRuntime.kt`. Its package must not change: the prebuilt
`libdshengine.so` exports `Java_io_github_jackwener_dsh_engine_NodeRuntime_nativeStart`.

Name collisions: none. Existing jniLibs hold only proot libs and `libglibc-enosys.so`, so `libc++_shared.so` has a single copy
(the DSH one).

## Engine JS bundle (`engine/`)

`:app:buildDshEngine` runs `node engine/scripts/build-engine.mjs` (Node port of DSH's `js/build-engine.sh` +
`js/scripts/make-zip.py`) when an input under `engine/` changes, and writes `app/src/main/assets/engine.zip` +
`engine.sha256` (git-ignored, like the jniLibs). The staging tree is `build/dsh-engine/stage/` (= the zip's tree plus
the build host's own native packages, so `node --test engine/test/` can run the engine there).

Copied from DSH-Android `js/` at `DSH_REF` (Apache-2.0). Files that allow comments carry a header naming their source;
these do not, so they are listed here:

| claude-phone path | DSH-Android source | Changes |
|---|---|---|
| `engine/package.json`, `engine/package-lock.json` | `js/engine/package.json`, `js/engine/package-lock.json` | none (dsh 0.3.0-rc.2 per `engine/package.json`; pnpm stays in the lockfile but is pruned from the bundle) |
| `engine/packages/*/package.json` | `js/packages/*/package.json` | bundle-android: no plugin-device / plugin-extensions dependencies, description |
| `engine/packages/llm-service-lite/**` | `js/packages/llm-service-lite/**` (vendored `@snnh/dsh-llm-service-lite` 0.2.1, MIT) | none (verbatim; patches 14, 16-18, 22-24 target it) |
| `engine/patches/01-…26-*.patch`, `engine/patches/UPSTREAM.md` | `js/patches/*` | none for 01-24; 25-26 are claude-phone additions (see below) |

The `package.json` files of DSH's own packages declare `"license": "MIT"`; the DSH-Android repository is Apache-2.0.

Not taken: `plugin-device` (phone tools reach dsh as the `phone` MCP server), `plugin-extensions` (no third-party dsh
plugins, so no bundled pnpm either), DSH's tests and host scripts. pi-ai's `anthropic` OAuth login is off: the
`llm-pi-ai` row is disabled in `cordis.patch.yml` and `@earendil-works/pi-ai` with the provider SDKs only it reaches is
pruned; the build fails if either changes. Anthropic models stay reachable through `llm-service-lite` with an API key.

claude-phone patches (applied after the DSH-Android 01-24 set; the full `engine/patches/` tree is
28 files: 01-26 and 90-93):

- `90-approval-args.patch`: dsh's SDK `approval/request` carries `input` (always an object): the tool call's arguments.
  dsh's tool pipeline and plugin-guard pass them; plugin-guard adds `command` + resolved `cwd` for shell tools and the
  resolved `path` for `write` / `edit`.
- `91-guard-no-auto-allow.patch`: plugin-guard no longer auto-allows read-only shell commands, writes inside
  HOME/TMPDIR or `sensitive` device reads; every `bash` / `write` / `edit` call asks the app. Unattended task sessions
  also route `read` / `read_image` / `grep` / `glob` through the app allow-list; chat reads stay direct. The hardline
  still blocks first, without asking.
- `92-require-guard.patch`: the SDK server's `initialize` waits for the loader and refuses to proceed unless
  plugin-guard is mounted (its `android/session/permission` method resolves). A higher patch layer that disables or
  replaces the `android-guard` row therefore leaves the engine unable to start a session.
- `93-approval-reason.patch`: the approval request carries a reason the app can show the user.
- `25-mcp-read-only-hint.patch` / `26-mcp-tool-meta.patch`: MCP read-only/tool-metadata hints for the phone-mcp bridge.

Gate hardening beyond the patches: plugin-guard's `askTools` is a fixed floor plus config (`ASK_FLOOR`: bash, pwsh,
terminal_open, terminal_send, write, edit, apply_patch, str_replace_editor), so a layer cannot empty it. The build
verify step (`engine/scripts/profile-check.mjs` on `--dump-config` of the shipped profile) fails if `android-guard` is
missing or disabled, if `tool-fs.applyPatch` is not false, or if any terminal_* / str_replace_editor row is mounted.
