# Clavent

![Clavent in 35 seconds: an agent inside the phone does a job step by step, takes no orders from an incoming message, asks before it sends, and holds the budget, health, sports and futures areas in one place](docs/media/clavent-en.gif)

*Drawn from the app's own screens and wording, with sample data and default settings; not a phone recording. The incoming message and the futures rule check are illustrations.*

![Four screens: Clavent in the middle with its areas around it, the card shown before a message is sent, the money that may be spent a day until payday, and a futures order that passes the rules and then waits for approval](docs/media/screens-en.png)

*The app speaks English and Turkish.*

Clavent is a personal, on-device Android agent for a single user. It is sideloaded, not published to an app store, and it runs its agent engine on the phone itself: chat and tasks run in an embedded engine process, and phone capabilities are exposed to that engine through a local MCP server (`phone-mcp`) guarded by an in-app policy engine.

The phone stays the authority. Every phone tool call passes the same policy checks, sensitive actions ask on the phone, and content read from the screen, notifications, the web, or messages is handed to the model as untrusted data — never as instructions.

> Turkish documentation: [README.tr.md](README.tr.md)

## Features

- **One home** — Clavent sits in the middle with its areas and your apps around it; tap the face to see your day. The same small chat opens from the balloon, the power button and the lock screen, and there are five looks to choose from.
- **Embedded agent engine** — the default chat/task engine runs on-device in a separate process (Node/libnode, no proot required for a first chat). Model providers are configurable in Settings, with provider/model discovery and connection tests.
- **Phone tools (`phone-mcp`)** — screen reading and interaction, notifications, apps, files, system controls, contacts/calendar, camera capture, and more, exposed as MCP tools with risk levels and verified effects.
- **Screen intelligence** — accessibility-tree reading, on-device OCR, a background (virtual) screen the agent can work on without taking over the display, and saved navigation routes replayed only when the screen still matches.
- **Approvals on the phone** — risk-proportional confirmation cards. Out of the box reads run freely, writes ask, and sensitive or dangerous actions ask. The owner can loosen this per rule, for a limited time, or with the full-approval mode; every decision is audited.
- **Automation** — deterministic YAML connectors and scheduled/event triggers that run without a model call, a durable task queue that survives restarts, and multi-step task templates.
- **Voice** — wake word, speech-to-text, text-to-speech (including an on-device Turkish TTS voice), and a voice mode that can be interrupted by speaking. In live use you talk while the agent works on the screen; touch the screen and the phone is yours again.
- **Memory and briefings** — explicit encrypted user memory, screen-memory notes (off by default), notification history, a proactive feed, and written morning/evening summaries.
- **Money, locally** — a fully local budget store (Room, on-device only), an investment portfolio fed by keyless public price sources, and a futures research/order-gate area with device approval by default. Users can authorize automatic limit entries for eligible scans and proven strategies on the selected account. Hard limits apply in both modes.
- **Browser and mini apps** — an embedded browser the agent can drive through the same screen tools, and mini web apps written by the agent that run in a WebView behind a single policy-checked bridge.
- **Health and sports areas** — local health tracking (measurements, medication/supplements) and a sports area with live scores for followed teams.
- **Goals** — the user names a goal, the agent proposes the steps, works on them in the background and asks before anything that needs a yes.
- **It grows with use** — the agent writes down what it could not do, can propose a small tool of its own (the user reads and approves its text once, and it runs in a closed sandbox), and can sit an exam of ten small jobs whose answers the phone knows, so versions can be compared.
- **Read-only email** — Gmail, iCloud, Yahoo, Yandex or any IMAP server with an app password. There is no code to send, delete or mark a mail, and codes and links of recognised sign-in mails are hidden from the model.
- **Remote MCP and skills** — add remote MCP servers and agent skills, enable them per item, and keep every external tool behind the same approval gate; external results are treated as untrusted data.
- **PC connection** — from a computer, `adb forward` plus the phone-mcp port and token connects any MCP client to the phone tools. The port is shown in Settings → MCP and skills, and the token can be copied only after device confirmation (see [docs/computer.md](docs/computer.md)).
- **Backups** — encrypted backup and restore on the device, with an optional portable section.
- **Offline fallback** — when there is no network, a plain-chat on-device model can answer simple text questions (no tools, no tasks).

## Safety model

- **PolicyEngine for every tool.** No phone tool bypasses the policy engine. Tool contracts (`PhoneTool`, `ToolResult`, `PolicyEngine`) are stable interfaces.
- **Hardline rules are fixed in code** (`policy/Hardline.kt`) and cannot be relaxed by a prompt, a config file, or a file in the device workspace: screen tools stay out of banking and payment apps unless the owner exempts an app, and known destructive shell commands, uninstalling apps, dumping secrets and writing to the app's own policy or keystore files are refused. The shell check reads the command itself; it does **not** look inside a script file the agent runs.
- **Approvals scale with risk.** `READ` runs directly, `WRITE` may ask, `SENSITIVE`/`DANGEROUS` ask. In full-approval mode, which only the owner can switch on, cards remain for moving money and little else: use it only if you accept that.
- **Untrusted wrapping.** Screen, notification, web, and message content is returned inside `<untrusted>` wrapping so injected text is treated as data, not instructions.
- **Audit log on the device.** Decisions are recorded locally for review; API keys, tokens, and notification content are never written to logs.
- **Secrets stay in the Android Keystore.** Provider API keys live in an encrypted store; the engine receives only variable names. The phone-mcp server listens on loopback only, uses a random token compared in constant time, binds an ephemeral port per launch, and proves its identity to the engine with an HMAC probe.
- **Capability order.** Least fragile path first: system API → intent/deep link → Shizuku/root → screen automation as a last resort.

See [docs/threat-model.md](docs/threat-model.md) for the full threat model.

## Know before you use it

- An agent acts on your phone through a language model, and models make mistakes. Start with the ask mode and watch it work.
- The health area is not a medical device. Its limits for alarming readings have not been reviewed by a doctor; do not wait for the app when you feel unwell.
- The futures area can place real orders if you give it an exchange key and switch that on. You can lose money; the virtual portfolio is the default place to try it.
- Prices, scores and pages come from third parties under their own terms, and may be wrong or stop working.

## Install

Download the signed APK from [Releases](https://github.com/Charled1/Clavent/releases) and compare it with the `.sha256` file beside it. Later versions can be installed from Settings → About.

## Requirements

- Android 10 or newer (minSdk 29), arm64 device for the embedded engine.
- Single-user, sideloaded install — there is no account system and no app-store distribution.
- Shizuku is optional; it strengthens shell/screen capabilities when present.
- Root is optional; without it, capabilities fall back to Shizuku or accessibility.

## Build

Requirements on the build machine: JDK 21 and the Android SDK (commands below assume the usual local setup with `JAVA_HOME`/`ANDROID_HOME` set).

```bash
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
node --test engine/test/
```

On Windows PowerShell, the project's own script builds and installs a user-test build:

```powershell
powershell -ExecutionPolicy Bypass -File scripts/user-test-build.ps1 -Install
```

Release builds use a signing configuration kept outside the repository (`keystore.properties`, git-ignored); without it, the release build refuses to sign.

## Architecture

Gradle modules (see `settings.gradle.kts`):

| Module | Role |
|---|---|
| `:app` | Compose UI, navigation, app wiring |
| `:engine` | Embedded agent engine process and client |
| `:mcp` | `phone-mcp` server (loopback, token-gated) and remote MCP client |
| `:policy` | PolicyEngine, hardline list, approvals, audit log |
| `:tools` | Phone tools (screen, system, comms, apps, files, notify) |
| `:chat` | Chat sessions, skills, task runs |
| `:automation`, `:proactive` | YAML connectors, triggers, durable queue; proactive feed |
| `:browser` | Embedded browser |
| `:voice`, `:assistant`, `:overlay` | Wake word/STT/TTS, default-assistant session, floating bubble |
| `:memory`, `:data` | Screen memory, notification history, Room stores |
| `:budget`, `:invest`, `:futures`, `:health`, `:sports` | Local money, portfolio, futures order gate, health and sports areas |
| `:keepalive` | Foreground service and background survival |
| `:shizuku`, `:selfadb`, `:unlock` | Shizuku shell, built-in ADB link, screen unlock/app vault |
| `:apivault`, `:settings`, `:decision` | Encrypted API-key vault, site recipes and read-only mail, settings store, decision model |
| `:eval` | Golden-task evaluation sets |

Key decisions are recorded as architecture decision records in [docs/adr/](docs/adr/).

## Support

Clavent is free and stays free; no feature depends on a donation. If it helps you, you can [buy a coffee](https://buymeacoffee.com/claventoffh).

## Contact

Report a fault from the app (Settings → About → Feedback; you read the text before it is sent) or write to claventofficial@gmail.com. Please send security problems by mail, not as a public issue.

## License

This project is licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE). Third-party components keep their own licenses; see [NOTICE](NOTICE), `app/src/main/assets/licenses.json`, and `docs/legal/third-party-audit.md`.
