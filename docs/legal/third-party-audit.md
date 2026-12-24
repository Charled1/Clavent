# Third-party license and trademark audit

Date: 2026-12-15; resolution pass 2026-12-16. Baseline: `ed28e7ba` plus Job A (`ba56e4dc`, scraped sports sources removed).
Resolution pass (2026-12-16, branch `chore/license-audit-fixes`): the project license is now decided
and published (§0 — **fixed**), `NOTICE` and `app/src/main/assets/licenses.json` were regenerated
against the real dependency graph — every direct Gradle dependency of every module (drift-guarded
by `LicensesLogicTest`), every resolved artifact on `:app`'s `releaseRuntimeClasspath` (grouped by
family license where transitive), and all 491 npm packages that ship in `engine.zip` (486 lockfile
packages surviving the build's prune step + 5 local `engine/packages`) — the espeak-ng source offer
is documented (§3 — **documented**), `libglibc-enosys.so` is identified as project-built (§3 —
**fixed**), the ML Kit conflict and its options are recorded (§1 — **documented, still open**), and
the "Claude" name is tracked under B2 (§7 — **open, handled by B2**).
Scope: everything shipped in the APK and everything needed to build it, from
`gradle/libs.versions.toml`, the module `build.gradle.kts` files, `app/libs/`, `app/src/main/assets/`,
`app/src/main/jniLibs/`, `engine/`, and UI-visible brand names.

Compatibility column assumes the intended public distribution is **GPL-3.0** — decided by the owner
(2026-12-16: fresh public snapshot later) and now published (§0). Risk flags: `OK` /
`needs attribution` / `RISK`, plus resolution status **fixed** / **documented** / **open** from the
2026-12-16 pass. Anything not verified from a primary source in this audit is marked **unverified** —
never guessed.

Existing in-repo attribution found: root `LICENSE` (added 2026-12-16) and `NOTICE`,
`app/src/main/assets/licenses.json` (678 entries as of 2026-12-16: 29 hand-listed bundled/direct
components, 158 transitive Gradle artifacts from `:app`'s `releaseRuntimeClasspath`, 491 shipped npm
packages; shown in Settings › About › Licences), `app/libs/README.md`, `third_party/mika/{LICENSE,NOTICE}`,
`third_party/dsh-android/README.md`, `engine/packages/llm-service-lite/LICENSE`.

## 0. Blocker: the project itself has no license — FIXED (2026-12-16)

Resolved: the owner decided GPL-3.0. The full verbatim GNU GPL v3 text (downloaded from
<https://www.gnu.org/licenses/gpl-3.0.txt>, SHA-256
`3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986`, verified identical on a second
fetch) is now `LICENSE` at the root, and `README.md` / `README.tr.md` state GPL-3.0 instead of TBD.
Every "GPL-3.0 compatible" judgement below now has its distribution vehicle. Status: **fixed**.

## 1. Gradle dependencies — shipped in the APK

Source for versions: `gradle/libs.versions.toml` (verified 2026-12-15). Transitive dependencies are
not enumerated individually; they arrive under their own licenses via Maven (see action 5).

| Name | Version | License | Source of license info | GPL-3.0 OK? | Risk |
|---|---|---|---|---|---|
| AndroidX Core KTX (`androidx.core:core-ktx`) | 1.16.0 | Apache-2.0 | `licenses.json` + AndroidX release notes | Yes | needs attribution |
| AndroidX Activity Compose | 1.10.1 | Apache-2.0 | `licenses.json` | Yes | needs attribution |
| Jetpack Compose BOM + UI + Material3 (`androidx.compose:*`, resolved by BOM) | BOM 2025.07.00 (artifact versions per BOM; `licenses.json` records the BOM version) | Apache-2.0 | `licenses.json`, Compose BOM page | Yes | needs attribution |
| AndroidX Room runtime + ktx | 2.7.2 | Apache-2.0 | `licenses.json` | Yes | needs attribution |
| Ktor Server Core + CIO (`io.ktor:ktor-server-*`) | 3.1.3 | Apache-2.0 | `licenses.json`, ktor.io | Yes | needs attribution |
| kotlinx-serialization-json | 1.8.1 | Apache-2.0 | `licenses.json` (also in BOM of licenses screen) | Yes | needs attribution |
| kotlinx-coroutines-core | 1.10.2 | Apache-2.0 | `licenses.json` | Yes | needs attribution |
| Shizuku API + Provider (`dev.rikka.shizuku`) | 13.1.5 | Apache-2.0 | `licenses.json`, root `NOTICE` | Yes | needs attribution |
| Java Native Access (`net.java.dev.jna:jna`, declared inline in `app/build.gradle.kts:273`) | 5.14.0 (`@aar`) | LGPL-2.1-or-later | `licenses.json`, root `NOTICE` (**fixed 2026-12-16**: was missing from `NOTICE`) | Yes, with LGPL duties (keep JNA replaceable/relinkable, ship its license + source offer for JNA itself) | needs attribution |
| ML Kit Text Recognition (`com.google.mlkit:text-recognition`) | 16.0.1 | **Proprietary — Google ML Kit Terms of Service** (not an SPDX open license) | `licenses.json` (`LicenseRef-Google-ML-Kit`), developers.google.com/ml-kit | **No clear path**: binary-only SDK under Google's terms; embedding a proprietary SDK in a GPL-3.0 distribution conflicts with GPL's no-further-restrictions rule and blocks F-Droid-style redistribution | **RISK** |
| ML Kit GenAI Prompt (`com.google.mlkit:genai-prompt`, inline in `app/build.gradle.kts:262`) | 1.0.0-beta4 | **Proprietary — Google ML Kit Terms of Service**; beta API | `licenses.json` | Same as above; additionally a beta dependency in a public build | **RISK** |

Notes: Room compiler (KSP) and the Compose compiler plugin are build-time only (see §2). Compose /
AndroidX artifact versions beyond the BOM pointer were not individually re-verified in this audit.

**ML Kit / GenAI Prompt — GPL-3.0 conflict (documented 2026-12-16, still open).** Both artifacts
above (and their Google transitives: `com.google.mlkit:common`, `vision-common`, `genai-common`,
`genai-schema`, Play Services ML Kit modules on the release runtime classpath) are binary-only SDKs
under the Google ML Kit Terms of Service, a proprietary license. Bundling them into a GPL-3.0
distribution conflicts with GPL §6's no-further-restrictions rule: the app as distributed cannot be
exercised under GPL alone while it statically embeds proprietary AARs. The GPL "system library"
exception (§1) does **not** rescue this — it covers libraries normally included with the OS
(the Android platform), not SDK `.aar` binaries bundled into the APK. Options recorded for the
public build (decision deferred; no build change made in the license pass): (a) make ML Kit /
GenAI Prompt optional or removable in the public build (runtime-detected, app works without them),
(b) ship them only in a separate non-GPL build flavor, or (c) replace text recognition / GenAI
Prompt with open alternatives. Status: **documented — open** (decision needed before any public
GPL-3.0 redistribution). The beta status of `genai-prompt` 1.0.0-beta4 is a separate reason to
resolve (a)/(c) before publishing.

## 2. Gradle dependencies — build-time or test-only (not shipped)

| Name | Version | License | Source | Risk |
|---|---|---|---|---|
| Android Gradle Plugin, Kotlin Gradle plugins, KSP, Room Gradle plugin | AGP 8.12.0, Kotlin 2.2.0, KSP 2.2.0-2.0.2, Room plugin 2.7.2 | Apache-2.0 (AGP/Kotlin/KSP/Room) | `libs.versions.toml` plugin declarations; upstream project pages (not re-fetched here) — **unverified in this audit** | OK (build tools are not redistributed) |
| ktlint Gradle plugin + detekt | 12.1.2 / 1.23.8 | MIT (ktlint) / MIT (detekt) — **unverified in this audit** | `libs.versions.toml` | OK (build only) |
| Apache Commons Compress | 1.27.1 | Apache-2.0 | Root `build.gradle.kts` buildscript classpath ("Build-time only: unpacking Termux .deb packages") | OK (not shipped; no NOTICE entry needed, listed here for completeness) |
| XZ for Java (`org.tukaani:xz`) | 1.10 | Public domain (XZ for Java is in the public domain) — **unverified in this audit** | Root `build.gradle.kts` classpath only | OK (build only) |
| Conscrypt OpenJDK uber jar | 2.6.0 | Apache-2.0 — **unverified in this audit** | `testImplementation` only (`app/build.gradle.kts:286`) | OK (test only) |
| JUnit 4, AndroidX Test JUnit/Runner, Robolectric, Roborazzi (+ compose variant), Compose UI test JUnit4 | 4.13.2 / 1.2.1 / 1.6.2 / 4.15.1 / 1.42.0 / per BOM | Apache-2.0 / Eclipse-2.0 (JUnit) — **unverified in this audit** | `libs.versions.toml` test scopes | OK (test only) |

## 3. Vendored binaries in the repository

| Name | Version / pinned hash | License | Source of license info | GPL-3.0 OK? | Risk |
|---|---|---|---|---|---|
| sherpa-onnx static AAR (`app/libs/sherpa-onnx-1.13.8-static.aar`, SHA-256 in `app/libs/README.md`) | 1.13.8 | Apache-2.0 (sherpa-onnx) **with ONNX Runtime statically linked (MIT) and espeak-ng statically linked (GPL-3.0-or-later)** | `app/libs/README.md`, `licenses.json`, root `NOTICE`; sherpa-onnx repo LICENSE fetched 2026-12-15 (Apache-2.0). Exact espeak-ng copy identified 2026-12-16 from sherpa-onnx v1.13.8's `cmake/espeak-ng-for-piper.cmake`: `csukuangfj/espeak-ng` @ `ed530aa113046142eb5115cf2fc9157854d0ffe1` (archive SHA-256 `e4e262cbe34f7fe21f91f1ba3397f2728e1f30eafbae7853f2b753a9ed13f0dd` pinned there) | A GPL-3.0 app is compatible with this combination **provided corresponding source is offered**. Source offer published 2026-12-16 in `NOTICE`: sherpa-onnx v1.13.8 source (<https://github.com/k2-fsa/sherpa-onnx/archive/refs/tags/v1.13.8.zip>, build recipe `android/SherpaOnnxAar`) + espeak-ng fork archive (<https://github.com/csukuangfj/espeak-ng/archive/ed530aa113046142eb5115cf2fc9157854d0ffe1.zip>) + ONNX Runtime (MIT) upstream. Keep the offer attached to any redistribution of the AAR binary | **documented** (was RISK; residual duty is keeping the offer current) |
| DSH-Android prebuilt natives (`app/src/main/jniLibs/arm64-v8a/libnode.so`, `libdshengine.so`, `libdshnode.so`, `libdsh_flock.so`, `libdsh_pty.so`, `librg.so`, `libc++_shared.so`; git-ignored, fetched + hash-pinned by `:app:fetchDshNative`) | Node 24.22.1 via DSH-Android `@283a6eaf…`, release `native-node24.22.1-c5b68634a6` | Node MIT; ripgrep MIT-or-Unlicense; DSH-Android wrapper Apache-2.0; `libc++_shared.so` is LLVM libc++ (Apache-2.0 WITH LLVM-exception upstream) — exact prebuilt contents **unverified** beyond `third_party/dsh-android/README.md` | `third_party/dsh-android/README.md`, `licenses.json`, `NOTICE` | Yes for Node/ripgrep/Apache parts, subject to §5 | needs attribution |
| `libglibc-enosys.so` (tracked in `jniLibs/arm64-v8a/`) | — | **Project's own code — GPL-3.0** (the project license, now published in §0) | Built from the in-tree source `app/src/main/cpp/glibc_enosys.c` (`gcc -O2 -s -shared -fPIC -o libglibc-enosys.so glibc_enosys.c -ldl`, per that file's header) and committed together with the `.so` in `2cda3a87` ("Run Claude Code without proot (direct engine)", 2026-11-10); `.gitignore` confirms it is built from `src/main/cpp` and committed. Identified 2026-12-16 | Yes — it is part of this project, not a third-party binary | **fixed** (was RISK/unverified; also listed in `licenses.json` and `NOTICE` under GPL-3.0) |
| Termux packages fetched at build time (proot, libtalloc, libandroid-shmem) for the legacy Linux add-on | per `fetchRuntime` task (ADR-0008) | proot GPL-2.0-or-later; talloc LGPL-3.0; libandroid-shmem BSD-2-Clause | Root `NOTICE` ("Used only by the optional legacy Linux add-on; no longer packaged into new APKs") | GPL-2.0-or-later code is GPL-3.0-compatible; LGPL duties apply to talloc if redistributed | needs attribution (legacy only; confirm no APK packages them) |

## 4. Bundled models, voices, fonts, icons, images

| Asset | Where | License | Source | GPL-3.0 OK? | Risk |
|---|---|---|---|---|---|
| Piper voice `tr_TR-fahrettin-medium` (model + tokens) — **downloaded on-device, not bundled** | `voice/…/PiperModel.kt`, pinned Hugging Face commit `ec73b891…`, SHA-256 per file | Dataset CC0 per MODEL_CARD; the card also states "Finetuned from U.S. English lessac voice" — lessac base-voice terms **unverified** | MODEL_CARD fetched 2026-12-15 from the pinned HF repo; HF API record for `csukuangfj/vits-piper-tr_TR-fahrettin-medium` carries no license tag | CC0 dataset: yes. Base-voice caveat unquantified | needs attribution (CC0 claim is dataset-level only) |
| espeak-ng-data Turkish subset (phontab/phonindex/phondata/intonations/tr_dict/lang/trk/tr) — downloaded with the voice | same pinned commit | GPL-3.0-or-later (espeak-ng) | `licenses.json`, `NOTICE`; upstream espeak-ng repo | Yes under GPL-3.0, with source offer for the data files (upstream source available) | needs attribution |
| Silero VAD int8 ONNX (`assets/silero_vad.int8.onnx`) | bundled | MIT | Upstream `snakers4/silero-vad` LICENSE fetched 2026-12-15 (MIT, © Silero Team); `licenses.json`, `NOTICE` agree | Yes | needs attribution |
| Sherpa-onnx keyword-spotting model zipformer-gigaspeech-3.3M-2024-01-01 (`assets/kws/*.onnx`, tokens, keywords) | bundled | Apache-2.0 as recorded in `licenses.json`/`NOTICE` (k2-fsa/sherpa-onnx is Apache-2.0 — LICENSE fetched 2026-12-15); GigaSpeech training-data terms **unverified** | `licenses.json`, `NOTICE` | Yes for the model weights as published | needs attribution |
| Fonts | **none bundled** (no `res/font/`; system fonts only) | — | directory listing 2026-12-15 | — | OK |
| Icons | `CpIcons.kt` hand-drawn vector paths ("drawn here because the material-icons artifact is not a dependency"); `res/drawable/ic_clavent*.xml` own launcher vectors | Project's own code (unlicensed until §0 is resolved) | file headers/comments | — | OK |
| Images | no bundled photos/raster art found; launcher icons are vectors | — | `res/` listing | — | OK |
| Team/league logos | **none shipped**; the BYOK sports source deliberately ignores provider `logo` fields and the UI shows initials | — (provider logos are not licensed for redistribution; cf. ADR-0067 §7) | `LiveFootballParse.kt` ignores `logo` keys; ADR-0067 | — | OK |

Note on Piper voices generally: many Piper voices are published under CC0, but others carry
non-commercial or dataset-restricted terms. This app downloads exactly one voice (above); no other
Piper voice is bundled or fetched. Any future voice addition needs its own audit line.

## 5. Embedded Node / DSH engine and its patches

| Component | Version | License | Source | GPL-3.0 OK? | Risk |
|---|---|---|---|---|---|
| Node.js (`libnode.so`) | 24.22.1 | MIT (Node bundles third-party deps under their own licenses in its LICENSE) | `third_party/dsh-android/README.md`, `licenses.json`, `NOTICE` | Yes | needs attribution |
| ripgrep (`librg.so`) | bundled with DSH-Android prebuilt | MIT OR Unlicense | `licenses.json`, `NOTICE` | Yes | needs attribution |
| `@deepseek-ai/dsh` (npm, run inside engine.zip) | **0.3.0-rc.2** per `engine/package.json` (verified in staged bundle `package.json` license field: MIT) | MIT | `engine/package.json`, staged `node_modules/@deepseek-ai/dsh/package.json` | Yes | needs attribution — **fixed 2026-12-16**: `licenses.json`, `NOTICE` and `third_party/dsh-android/README.md` now say 0.3.0-rc.2 |
| DSH-Android JS packages (`@dsh-android/bundle-android`, `plugin-guard`, `plugin-mode`, `plugin-account`) in `engine/packages/` | 0.1.0 | MIT (per `licenses.json`; DSH-Android repo itself Apache-2.0 — both recorded in `third_party/dsh-android/README.md` §"Engine JS bundle") | `licenses.json`, `third_party/dsh-android/README.md` | Yes | needs attribution |
| `@snnh/dsh-llm-service-lite` (vendored verbatim in `engine/packages/llm-service-lite/`) | 0.2.1 | MIT | `engine/packages/llm-service-lite/LICENSE` (kept in tree), `licenses.json`, `NOTICE` | Yes | OK |
| Engine patches 01–26 + 90–93 (`engine/patches/*.patch`, 28 files) applied to the MIT dsh tree at build | — | Modifications to MIT code; patch files themselves become project code | `engine/patches/`, `third_party/dsh-android/README.md` | Yes (MIT permits modification; keep original copyright/license notices — the npm packages retain their LICENSE files inside the bundle) | needs attribution — **fixed 2026-12-16**: `NOTICE` now says "patches 01-26 and 90-93 (28 patch files)" and the dsh patch count is drift-guarded via the engine pin in `LicensesLogicTest` |
| Rest of the npm dependency tree inside `assets/engine.zip` (after pruning) | pinned by `engine/package-lock.json` | Each package its own license | Recomputed 2026-12-16 from `engine/package-lock.json` (738 lockfile packages, each carrying a `license` field) minus the build's prune set (`engine/scripts/build-engine.mjs` `prune()` + the 85 `@earendil-works/pi-ai`-only packages from `unreachable.mjs`): **486 shipped lockfile packages + 5 local `engine/packages` = 491**, enumerated by name+version+license in `licenses.json` (445 MIT, 17 Apache-2.0, 12 ISC, 5 BlueOak-1.0.0, 5 BSD-3-Clause, 1 MPL-2.0 `@deepseek-ai/libreoffice-kit`, 1 Python-2.0, 1 `(BSD-2-Clause AND MIT)`, 1 `@img/sharp-wasm32` "Apache-2.0 AND LGPL-3.0-or-later AND MIT", 1 0BSD, 1 `(MIT OR CC0-1.0)`, 1 BSD-2-Clause); consistent with the 487 LICENSE files counted in the staged bundle on 2026-12-15 | Per-package; MPL-2.0 is GPL-compatible via its secondary license, LGPL-3.0-or-later in the sharp compound is GPL-3.0-compatible — both noted for the public build | needs attribution — **fixed 2026-12-16**: all 491 are in `licenses.json` (was 6); the per-package LICENSE files in the zip remain the operative notices |
| `pnpm` 11.28.9 (declared in `engine/package.json`) | 11.28.9 | MIT (upstream pnpm) — **unverified in this audit** | `engine/package.json` comment says it is pruned from the bundle | Yes if pruned (not shipped) | OK if the pruning claim holds (build log 2026-12-15 shows pruning ran) |

## 6. JS assets and other bundled content

| Asset | License | Source | Risk |
|---|---|---|---|
| Lightweight Charts standalone build (`assets/chart/lightweight-charts.standalone.production.js`), pinned npm 4.2.0 + SHA-256 in `app/build.gradle.kts` (`fetchLightweightCharts`) | Apache-2.0 (TradingView) | `licenses.json`, root `NOTICE` | needs attribution |
| `assets/chart/chart.js`, `index.html` | Project's own JS glue (unlicensed until §0 resolved) | — | OK |
| `assets/engine.zip` | See §5 | built by `:app:buildDshEngine` | see §5 |
| `assets/licenses.json` | Project data file (the in-app attribution list itself) | — | OK (but stale, §8) |
| `assets/knowledge/*.md`, `assets/skill-library/*.md`, `assets/dsh-skills/vadeli-analiz/SKILL.md`, `assets/home_ideas/*.json` | Project's own content (unlicensed until §0 resolved) | — | OK |
| `.claude/skills/**` + `skills-lock.json` (agent skills, incl. `android-development`, `material-design-3-ui`, `mcp-builder` with their own LICENSE files) | Per-skill upstream licenses (several LICENSE files present in tree) | `skills-lock.json` sources | OK — development tooling only, **not shipped in the APK** |

## 7. Brand names in UI text and strings

Nominative use (naming a service the app connects to) is generally low-risk; implying endorsement or
using another's logo/wordmark as the app's own brand is not. Findings:

| Brand | Where | Assessment | Risk |
|---|---|---|---|
| **Claude** (package `dev.claudephone`, repo/app codename "claude-phone"; launcher label is `@string/app_name` = "Orion") | manifest, package names, docs, code identifiers | "Claude" is Anthropic's trademark; the user-facing name is already "Orion", which reduces exposure, but the package/repo name still trades on it. Not assessed by counsel here | **open — handled by B2** (`dev.claudephone` → `dev.clavent`, repo/docs rename; recorded 2026-12-16, not part of the license pass) |
| **Binance** | Futures strings (`futures_*`, `gate_*`, `cockpit_*`): connecting to Binance USDⓈ-M / demo APIs is the feature; no "not affiliated" disclaimer found in strings | Nominative use is defensible; absence of an affiliation disclaimer is the gap | needs attribution (add disclaimer) |
| **WhatsApp** | `assets/knowledge/whatsapp.md`, example prompt strings ("WhatsApp mesajlarımı özetle") | Describes the user's own messaging app; no WhatsApp branding/logos used | OK |
| **Google / ML Kit / Android** | ML Kit features; platform references | Nominative; the license risk is the ML Kit SDK itself (§1), not the name | OK (name) / RISK (SDK, §1) |
| **OpenAI** | Provider labels "OpenAI uyumlu (chat)", "OpenAI Responses" | Compatibility naming for user-configured endpoints | OK |
| **DeepSeek / DSH** | Engine bundle includes a `dsh-brand` package; user-facing assistant name is "Orion" | Whether the shipped engine displays DeepSeek branding in-app is **unverified** in this audit | unverified |
| **TradingView** | Lightweight Charts credit in `NOTICE` only; no TradingView branding in the chart UI found | Apache-2.0 attribution duty only | OK (attribution per §6) |
| **ESPN / EuroLeague / TVF** | Removed from sports in Job A on this branch; historical mentions remain in `docs/adr/0046*`/`0067` only | No shipped code or strings reference them as sources anymore | OK |
| **live-football-api** | New BYOK empty-state strings (`sports_no_key` in values + values-tr) name the provider the user must supply a key for | Nominative | OK |
| **beIN Sports etc.** | Only in test fixtures (`SportsToolsTest` sample TV string) | Not shipped | OK |
| **Xiaomi / HyperOS / Shizuku** | Setup/device strings | Nominative device/platform references | OK |

## 8. Prioritized required actions

1. **Publish the project's own license (§0).** — **FIXED** 2026-12-16: GPL-3.0 decided, verbatim
   text in `LICENSE` (SHA-256 in §0), both READMEs updated.
2. **Decide ML Kit's fate (§1).** Text Recognition 16.0.1 and GenAI Prompt 1.0.0-beta4 are
   proprietary Google SDKs. For a GPL-3.0 public release this needs a legal decision: replace them
   (e.g. an open OCR / on-device alternative), or distribute under terms counsel accepts. Also drop
   the beta GenAI dependency or pin a stable replacement. — **DOCUMENTED, still OPEN**: the conflict
   and the options (optional/removable in the public build, separate flavor, or replacement; the
   system-library exception does not apply to bundled AARs) are recorded in §1; no build change was
   made in the license pass.
3. **Provide corresponding source for the sherpa-onnx AAR (§3).** The static AAR embeds espeak-ng
   (GPL-3.0-or-later). Publish/link the exact sources + build recipe for sherpa-onnx 1.13.8 as built
   (or switch to a non-static/dynamic build where espeak-ng is a separate, replaceable library).
   Until then do not redistribute the AAR binary under GPL-3.0. — **DOCUMENTED** 2026-12-16: exact
   source offer (sherpa-onnx v1.13.8 tag + espeak-ng `csukuangfj/espeak-ng@ed530aa…` archive) is in
   `NOTICE` and §3; keep it with any redistribution.
4. **Identify `libglibc-enosys.so` (§3)** — add origin/license note or remove the file. — **FIXED**
   2026-12-16: project-built from `app/src/main/cpp/glibc_enosys.c` (commit `2cda3a87`), GPL-3.0;
   recorded in §3, `NOTICE` and `licenses.json`.
5. **Regenerate attribution from the real dependency graph.** — **FIXED** 2026-12-16 for the current
   tree: `licenses.json` regenerated from `:app:dependencies --configuration
   releaseRuntimeClasspath` (all 176 resolved artifacts: direct ones individually, transitives under
   family licenses) + `engine/package-lock.json` minus the prune set (491 shipped npm packages);
   `NOTICE` refreshed (JNA, Ktor, AndroidX/Kotlinx added; "patches 01-24" fixed to 01–26 + 90–93;
   dsh 0.3.0-rc.2; espeak-ng source offer; libglibc-enosys origin). Drift is now guarded by
   `LicensesLogicTest`, extended to scan **every module's** build file and to anchor the engine pin
   and prune absences (pnpm/pi-ai). Remaining nicety: generating the files in CI from the lockfiles
   instead of checked-in regeneration. — needs attribution (guard in place)
6. **Trademark pass (§7).** Add a "not affiliated with Binance" (and similar) disclaimer near the
   futures/Binance surfaces; decide the public name/package (`claude-phone` vs "Orion") before
   announcing; check whether the engine's `dsh-brand` package surfaces DeepSeek branding in-app. — mixed RISK/unverified.
   Update 2026-12-16: the "Claude" package/repo name is **open, handled by B2** (`dev.clavent`);
   the Binance disclaimer and the `dsh-brand` check remain open.
7. **Voice additions need per-voice audit (§4).** The one shipped voice (Fahrettin) rests on a
   CC0 *dataset* claim with an unverified lessac base-voice caveat. Do not add further Piper voices
   (several are non-commercial) without recording license + source per voice. Keep the espeak-ng-data
   source offer with the download. — needs attribution
8. **Confirmed clean — keep it that way:** no bundled fonts, no team/league logos (provider `logo`
   fields ignored since Job A), own hand-drawn icons, Termux/proot binaries not packaged into new
   APKs (verify at release time, since they are fetched by a build task).
