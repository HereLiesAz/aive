# Platform parity

What each build of The Aive can do: **distributed compute** (a pool of the keeper's own devices), **remote access** (reaching this device from another one), local CLI agents, chat bots, role surfaces and local models. How each works: [DISTRIBUTED_COMPUTE](architecture/DISTRIBUTED_COMPUTE.md), [Remote API](Remote-API.md), [A2A](A2A.md), [CLI](CLI.md).

Legend: **yes** it works; **limit** the platform cannot do it, and the app says so in Settings (This device for remote access, Other devices for compute pools); **decision** the owner chose to leave it out of that build (a release decision, not a platform rule); **not built** it could exist and does not.

Builds: **Play** is the Android Google Play build; **GitHub** is the Android GitHub release build; **Desktop** is the JVM app; **CLI** is `aive serve` / `aive run`.

## Distributed compute

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Join a pool as a worker | decision | yes (`script`, `github-action`, `repository-operation`) | yes (`repository-operation`, `github-action`) | `aive serve`, off unless `AIVE_COMPUTE=1` (`repository-operation`; see [CLI](CLI.md#compute-pool)) |
| Offload a step to a pool | decision | yes | yes | wired for a saved hive with a distributed step; the CLI cannot make one |
| Relay URL, pool, device name | decision | yes (Other devices) | yes | environment variables |
| Pair devices (tasks travel sealed, between paired devices only) | decision | yes (Other devices; Android 12 and up) | yes | `AIVE_COMPUTE_PAIRED_NODES` |
| Pool token | decision | yes (Keystore) | yes (OS store, or `AIVE_RELAY_TOKEN`) | `AIVE_RELAY_TOKEN`, or the OS store |
| Join with an invite code | decision | yes (Other devices) | yes (Other devices) | `AIVE_COMPUTE_INVITE` |
| Make an invite code for a new device | decision | yes (Other devices) | yes (Other devices) | not built |
| Pool owner token (first device, revoke others, re-enrol) | decision | yes (Keystore, in-app field) | yes (OS store, in-app field; `AIVE_RELAY_OWNER_TOKEN` still works) | `AIVE_RELAY_OWNER_TOKEN` |
| Per-device identity and enrolment | decision | yes (Android Keystore key) | yes (OS store key) | yes (OS store key, its own account) |
| List enrolled devices, revoke one | decision | yes | yes | not built |
| Hold work while metered (Other devices switch) | decision | yes | n/a: a desktop cannot see whether its network is metered | not built |
| Hold work until plugged in (Other devices switch) | decision | yes | yes (reads the power source) | `AIVE_COMPUTE_REQUIRE_EXTERNAL_POWER=1` |
| Hold work when hot | decision | yes (thermal status, battery temperature) | n/a (no sensor read) | not built |
| Say why a device holds work | decision | computed and published as a node capability; nothing in the world draws it yet | same | not built |
| Host the relay | not offered in an app | not offered in an app | not offered in an app | `computeRelay/` is its own server (Ktor/CIO), run it anywhere; `aive serve` does not host it |

Notes.

- **Why Play is a decision.** The owner has not released compute pools in Play 1.0 (`DISTRIBUTED_COMPUTE_AVAILABLE = false` in `androidApp/src/play`). The Other devices section is reduced to one line saying compute pools are not in the Play version.
- **One rule everywhere.** `computeWorkDecision` (shared, pure, `ComputeWorkGateTest`) decides sharing, heat, network and power the same way on every platform. A platform that cannot tell passes `null`. Each hold is published as a node capability; nothing draws the reason.

## Remote access

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Local control API (HTTP, loopback, token) | no HTTP API: IDEaz (companion app, not part of this repository, not yet released) on the same phone would use the signature-protected bound service | same as Play | yes (port 41242) | yes (`aive serve`, port 41246) |
| Bound service for a companion app (IDEaz) on the same device | yes | yes | n/a | n/a |
| Remote relay link (host side, encrypted, off by default) | decision: needs the Play Console foreground-service declaration first (owner step) | yes (foreground service; manifest declares it for this build only) | yes (also with the window closed, from the tray) | yes (`aive serve` with `AIVE_REMOTE_ACCESS=on`) |
| Pairing (code, Copy, Share, Reset, revoke) | decision | yes | yes (no Share) | yes (`aive remote code`, `pair-again`, `off`) |
| A2A server (other agents start workflows here) | decision: same declaration | yes (off by default, loopback only, in the same foreground service) | yes (off by default; loopback, opt-in LAN over HTTPS with an allow list) | yes (`aive serve` with `AIVE_A2A_SERVER=on`, loopback only) |
| A2A client (connect to an agent by its card) | yes | yes | yes | yes |
| Launch a workflow over the relay | decision | yes, also with the app closed; a reviewed plan waits for the app (see below) | yes, also with the window closed; a reviewed plan waits for the window (see below) | yes, at once; a reviewed plan waits for `aive desk` |

Notes.

- **Relay Worker.** The default relay `https://aive-relay.hereliesaz.workers.dev` is deployed (`relay/`, by the central Cloudflare Worker Deploy workflow); a keeper can enter their own in the **Relay address** field.
- **Play remote access** needs the Play Console foreground-service (`specialUse`) declaration with a video; then `REMOTE_ACCESS_AVAILABLE = true` in `androidApp/src/play`, with the manifest entries moved.
- **Relay host.** The host side (`remote/RelayHostLink.kt`, `RelayHostRouter.kt`) is shared JVM code. Android, the desktop app and `aive serve` run it.
- **A2A server.** The core is shared (`a2a/A2aServer.kt`); the desktop app, `aive serve` and the Android GitHub build host it. On Android it has no network switch.
- **CLI pool worker.** `aive serve` joins a pool ([CLI](CLI.md#compute-pool)), but its worker runs work only for repositories linked to a project in the headless store (`aive run --repository` links one).
- **Workflows with the app closed.** On Android, the foreground service plans and starts a launch itself, and goes on with unfinished swarms, when no screen of The Aive exists ([Remote API](Remote-API.md#workflows-while-the-app-is-closed)). That is the GitHub build with Remote access or Agent server on. With both off, and in the Play build, there is no service: an unfinished swarm stands still until the app is opened. On the desktop, closing the window while Remote access or the agent server is on, or a swarm is working, leaves the app in the system tray, and launches start there as with the window open ([Remote API](Remote-API.md#with-the-window-closed)). Where the system has no tray, as is common on GNOME, closing the window ends the app and with it the relay link and the A2A server. Use `aive serve` there, and on a computer that has to answer with nobody signed in.

## Local CLI agents

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Vendor CLIs as agent providers (Claude Code, Codex, Gemini CLI, ...) | decision: not in the Play build (`CLI_RUNTIME_AVAILABLE = false`); Settings › This device says so in one line | yes, the same | yes (the programs the keeper installed) | yes (the ones turned on with `aive agents enable`; the headless engine runs them only after a person-approved plan, `HeadlessEngine.kt`) |
| Where they run | n/a | the app's private runtime (Termux bootstrap under proot), `arm64-v8a` only | the keeper's own computer | n/a |
| Install a CLI | n/a | built (`CliAgentHost`: apt or npm in the runtime; the first install downloads the runtime), Evolve › Local agents (Install, switch, Test, Sign in with a pasted token or key) | same (npm) | yes (`aive agents install`) |
| Repository | n/a | cloned by address (GitHub or GitLab; private only with **Pass its key variable** on); returned as a patch | a worktree of the linked Local repository, on a branch | n/a |
| Remove the runtime | n/a | Evolve › Local agents | n/a | n/a |
| Not offered on a phone | n/a | Grok Build, GitHub Copilot CLI, Cursor, Muse Code, Kilo Code, Aider, Goose, Crush (no known Android route) | n/a | n/a |

Notes. **Play has no Linux runtime** (a default the owner may overrule: set `CLI_RUNTIME_AVAILABLE = true` in `androidApp/src/play` and put the `github` source set's proot `jniLibs` back on `main`). Google Play's Device and Network Abuse policy forbids an app from downloading executable code from outside Play, and the runtime fetches a Termux bootstrap, packages and vendor CLIs after install. The Play build therefore packages no proot libraries, never constructs the runtime, offers no Local agents section and no "Run on this device" for GGUF models from the Store, and says so in one line under This device. The GitHub build, the desktop and the CLI keep them.

## Reporting offensive AI output

Google Play's AI-generated content policy expects an in-app way to report offensive AI output. Only Play asks for it, so only the Play build has it.

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Report link under what a creature said (log lines of agents and their thinking) | yes: opens the share sheet with the output, speaker and creature id pre-filled; nothing is sent by the app itself | not built (not required) | not built (not required) | not built (not required) |

Notes. It is one link under an agent's line in the log (`WorldLogView`), through `LocalAiOutputReport`. The keeper reads the pre-filled text and sends it themselves; it is addressed to the support address, `AiOutputReporting.SUPPORT_EMAIL` (`androidApp/src/play`). It carries no key and no other log line.

## Sharing with the maintainer

Off by default; [PRIVACY.md](PRIVACY.md#sharing-with-the-maintainer) says what is sent.

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Settings › This device › Diagnostics and sharing › Share with the maintainer | yes | yes | yes | not built |

## Chat bots

[Chat bots](Chat-Bots.md): a Telegram bot and a Discord bot for notifications, status and run control from the keeper's own chat. Outbound connections only.

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Telegram bot (long polling) | limit (a phone cannot hold the connection) | limit | built, off until a token is kept under Settings › Chat bots (Listen, pairing code, Unpair) | yes (`aive serve`, from the environment) |
| Discord bot (Gateway direct messages) | limit | limit | built, off (same) | yes (same) |
| `/status`, `/hives`, `/runs`, `/run`, `/stop` (confirmed) | limit | limit | built, off | yes |
| Notifications of what needs the keeper | limit | limit | built, off | yes |
| Post to my chat step | limit | limit | built, off | yes (fails with a reason until a bot is paired) |
| Token entry and pairing code in the app | n/a | n/a | built (Settings › Chat bots: bot token, Listen, the pairing code, Unpair, Forget token; `SettingsMore.kt`) | n/a (token from the environment; code printed on the daemon's output) |
| Approving or rejecting from chat | never | never | never | never |

## Role surfaces and local scripts

Headless runtime integrations a role can use without a provider: the spreadsheet and SQLite surfaces a role may attach, and a JavaScript step run on the device (`ScriptRunner.LocalSandbox`). The CLI registers neither (`cliApp`'s `HeadlessEngine` passes no role-surface runtime); the CLI would need `DesktopRoleSurfaceIntegration` and `DesktopJavaScriptExecutorIntegration` moved out of `desktopApp` first.

| Capability | Play | GitHub | Desktop | CLI |
|---|---|---|---|---|
| Spreadsheet surfaces (CSV, TSV, XLSX; app file, document, HTTPS, Google Sheet) | yes | yes | yes (`DesktopRoleSurfaceIntegration`; document URI is a path or `file:` URI) | not built |
| SQLite surfaces (query, app-owned mutation, replay-safe) | yes | yes | yes (JDBC, same `aive*` name reservation) | not built |
| Local JavaScript step (`LocalSandbox`) | yes (AndroidX JavaScriptEngine) | yes (AndroidX JavaScriptEngine) | yes (QuickJS in WebAssembly, `DesktopJavaScriptExecutorIntegration`) | not built |

Notes.

- Desktop surfaces live under `~/.aive/role-surfaces` (`spreadsheets/`, `databases/`, and one marker file per applied mutation key in `mutations/`); Android keeps the same pieces in the app's private storage and preferences.
- The on-device ONNX model code (choosing a processor, sessions, the memory vector model with its installer, LoRA adapters) is one copy in `shared/src/jvmOrtMain`; Android and desktop add only their providers, folders and downloader.
- The XLSX reader and writer is one class, `XlsxCodec` (`shared/src/jvmArchiveMain`), compiled into both JVM targets.
- A desktop script that returns a promise fails the step (local scripts stay synchronous there); on Android it completes with no output.

## Local model inference

Android and Desktop run ONNX models through the native ONNX Runtime ([Memory layer](Memory-layer.md)) and small text tasks through LiteRT-LM.

| Feature | Android | Desktop |
|---|---|---|
| LiteRT-LM generative runtime (small tasks, Qwen2.5-0.5B) | Yes (arm64-v8a, x86_64; CPU) | Yes (Windows x64, macOS arm64, Linux x64/arm64; CPU) |
| Store language models inside the app (LFM3, Qwen3; LiteRT-LM) | Yes, in both builds | Yes |
| Store GGUF models with llama.cpp ([Local-GGUF.md](Local-GGUF.md)) | GitHub build (llama.cpp from the Linux runtime) | Yes, with the llama.cpp installed on the computer |
| LiteRT-LM prompt-prefix reuse (cloned primed session per role) | Yes (same engine) | Yes (same engine) |
| ONNX Runtime prompt-prefix reuse (held `present.*` of the role head, small tasks only; shared `OrtPrefixReuse`) | Yes (multi-token tail on the cache branch not yet run on a device) | Yes (same chunked cache-branch reads the plain path already does) |
| Prompt-reuse status shown in Settings > This device | Not drawn (the figures are kept, `LocalPlannerSetting.promptReuse`) | Not drawn |

## World layout: phone and desktop window

A phone has one dock: the open windows (a place, the queen's card, a note) stack over the bottom of the world in `DialogDock`, sharing height with the chat, which gives way to them (`ChatDetents`, `DialogManager`).

A desktop window (`isDesktopApp()`) has three columns, and the chat shares height with nothing:

| Column | Holds | Source |
|---|---|---|
| Left | The popup windows: the open place's panel (`WorldPlacePanel`), then what the world presents as windows, in the order they opened: a creature's card, a note, the camera's controls, the Memory search (`DialogManager` + `DesktopWindowStack`) | `SpatialWorld.kt`, `DesktopColumns.kt` |
| Middle | The chat alone (`WorldPrompts`, `dialogsApart`; its height is the detent fraction of the room under the HUD's top) | `WorldPrompts.kt`, `ChatDetents.kt` |
| Right | The dialogs that hold lists of options: Settings, what waits on the keeper (asks, the plan, MCP consent), the queen's card (`SettingsPanel`, `WorldPromptDialogs`, `QueenCard`) | `SpatialWorld.kt` |

The left and right are each window's *preferred* side. `placeDesktopItems` (pure, tested) decides the side it stands on: when a column would press its windows below their floors, or leave them all cramped (together wanting more than the column's height), its newest window that fits whole in the other column moves there; it comes back once its own side has 24dp to spare, and an item keeps its side otherwise (no flapping). When both columns are full nothing moves and each shrinks its windows towards their floors. `DesktopSideColumns` draws every window once, keyed by id, in one layout, so a window keeps its state when it changes side; Escape order does not depend on the side.

Each side column starts under the HUD's bar (80dp), keeps clear of the rail of places and the system bar at its bottom (`desktopColumnBottom`), never of the chat, and shares its own height among the windows in it (each is given a bounded height by `shareRoom`, so nothing scrolls inside a scroll). Widths come from `desktopColumnWidths`: side columns 440dp and the chat up to 640dp, narrowing the chat to no less than 480dp, then the side columns to no less than 320dp as the window narrows. Below about 1200dp the side columns reach over the chat's edges. Escape and Back close the topmost surface as before (`surfaceToClose`; a window in the left column counts as a docked dialog, except the Memory search, which Escape leaves alone).
