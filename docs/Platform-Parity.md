# Platform parity: distributed compute and remote access

What each build of The Aive can do for **distributed compute** (a pool of the keeper's own devices) and **remote access** (reaching this device from another one). Written from the code and checked against the [roadmap](roadmap.md), `PRIVACY.md`, [DISTRIBUTED_COMPUTE](architecture/DISTRIBUTED_COMPUTE.md), [Remote API](Remote-API.md), [A2A](A2A.md) and [CLI](CLI.md).

Legend: **yes** it works; **limit** the platform cannot do it, and the app says so in Settings (This device for remote access, Other devices for compute pools); **decision** the owner chose to leave it out of that build (a release decision, not a platform rule); **not built** it could exist and does not yet (see "What remains").

Builds: **Play** is the Android Google Play build; **GitHub** is the Android GitHub release build; **Desktop** is the JVM app; **Web** is the PWA (Wasm); **CLI** is `aive serve` / `aive run`.

## Distributed compute

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Join a pool as a worker | decision | yes (`script`, `github-action`, `repository-operation`) | yes (`repository-operation`, `github-action`) | limit (a tab cannot stay connected once it sleeps) | not built |
| Offload a step to a pool | decision | yes | yes | not built (feasible as an origin, see below) | not built |
| Relay URL, pool, device name | decision | yes (Other devices) | yes | limit | not built |
| Pool token | decision | yes (Keystore) | yes (OS store, or `AIVE_RELAY_TOKEN`) | limit | not built |
| Pool owner token (revoke others, re-enrol) | decision | yes (Keystore, in-app field) | yes (OS store, in-app field; `AIVE_RELAY_OWNER_TOKEN` still works) | limit | not built |
| Per-device identity and enrolment | decision | yes (Android Keystore key) | yes (OS store key) | not built | not built |
| List enrolled devices, revoke one | decision | yes | yes | not built | not built |
| Hold work while metered (Other devices switch) | decision | yes | n/a: a desktop cannot see whether its network is metered | limit | not built |
| Hold work until plugged in (Other devices switch) | decision | yes | yes (reads the power source) | limit | not built |
| Hold work when hot | decision | yes (thermal status, battery temperature) | n/a (no sensor read) | limit | not built |
| Say why a device holds work | decision | computed and published as a node capability; nothing in the world draws it yet | same | limit | not built |
| Host the relay | not offered in an app | not offered in an app | not offered in an app | limit | `computeRelay/` is its own server (Ktor/CIO), run it anywhere; `aive serve` does not host it |

Notes.

- **Why Play is a decision.** The 1.0 scope ([roadmap](roadmap.md)) holds distributed compute back from the Play build. An older code comment blamed the shared-token trust model; per-node identity has since replaced it, so the honest wording is "the owner has not released it in Play 1.0". The Other devices section is reduced to one line saying compute pools are not in the Play version.
- **Why Web is a limit.** A browser tab cannot keep a WebSocket alive once it sleeps, cannot run the executors that use the keeper's stored tokens, and holds those tokens in page-readable storage. Publishing work to a pool *as an origin* is technically possible (the relay client is plain Ktor WebSockets), but the node signer is synchronous and Web Crypto is asynchronous; that is a redesign, not a flag (see "What remains").
- **One rule everywhere.** `computeWorkDecision` (shared, pure, `ComputeWorkGateTest`) decides sharing, heat, network and power the same way on every platform. A platform that cannot tell passes `null`. Each hold is published as a node capability; showing the reason under the device's row in Other devices is not built.

## Remote access

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Local control API (HTTP, loopback, token) | no HTTP API: IDEaz (companion app, not part of this repository, not yet released) on the same phone would use the signature-protected bound service | same as Play | yes (port 41242) | limit (a browser cannot listen) | yes (`aive serve`, port 41243) |
| Bound service for a companion app (IDEaz) on the same device | yes | yes | n/a | n/a | n/a |
| Remote relay link (host side, encrypted, off by default) | decision: needs the Play Console foreground-service declaration first (owner step) | yes (foreground service; manifest declares it for this build only) | not built | limit | not built |
| Pairing (code, Copy, Share, Reset, revoke) | decision | yes | not built | limit | not built |
| A2A server (other agents start workflows here) | not built | not built | yes (on by default, loopback; opt-in LAN with an allow list) | limit | not built |
| A2A client (connect to an agent by its card) | yes | yes | yes | yes | yes |
| Launch a workflow over the relay | decision | queued until the app is next opened (see below) | not built | limit | not built |

Notes.

- **Relay Worker.** The default relay `https://aive-relay.hereliesaz.workers.dev` has no deployed Worker yet (`relay/`, `npx wrangler@4 deploy`). Until it is, Remote access on GitHub only works with a relay the keeper enters under Advanced. Deploying it needs the owner's Cloudflare account.
- **Workflows over the relay** run on the runtime tied to the app's UI, so a `launch` is queued in memory and starts when the app is next opened on that device (Remote API, "Limitation"). Prompts run at once.
- **Mesh primitives.** `shared/.../mesh/` (pairing invitation, AES-GCM cipher, scheduler) compiles for every target, including Web Crypto, but no platform builds a mesh transport from it yet; it is not part of any flow above.

## Local CLI agents

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Vendor CLIs as agent providers (Claude Code, Codex, Gemini CLI, ...) | decision: not in the Play build (`CLI_RUNTIME_AVAILABLE = false`); Settings › This device says so in one line | yes, the same | yes (the programs the keeper installed) | no (a browser cannot run a program) | yes (the ones turned on with `aive agents enable`; the headless engine runs them only after a person-approved plan, `HeadlessEngine.kt`) |
| Where they run | n/a | the app's private runtime (Termux bootstrap under proot), `arm64-v8a` only | the keeper's own computer | n/a | n/a |
| Install a CLI | n/a | built (`CliAgentHost`: apt or npm in the runtime; the first install downloads the runtime), Settings › Local agents (Install, switch, Test, Sign in with a pasted token or key) | same (npm) | n/a | yes (`aive agents install`) |
| Repository | n/a | cloned by address (GitHub or GitLab; private only with Passing keys); returned as a patch | a worktree of the linked Local repository, on a branch | n/a | n/a |
| Remove the runtime | n/a | Settings › Local agents | n/a | n/a | n/a |
| Not offered on a phone | n/a | Grok Build, Cursor, OpenCode, Aider (no known Android route) | n/a | n/a | n/a |

Notes. **Play has no Linux runtime** (derived default, overrulable: set `CLI_RUNTIME_AVAILABLE = true` in `androidApp/src/play` and put the `github` source set's proot `jniLibs` back on `main`). Google Play's Device and Network Abuse policy forbids an app from downloading executable code from outside Play, and the runtime fetches a Termux bootstrap, packages and vendor CLIs after install. The Play build therefore packages no proot libraries, never constructs the runtime, offers no Local agents section and no "Run on this phone" for Store models, and says so in one line under This device. The GitHub build, the desktop and the CLI keep them.

## Reporting offensive AI output

Google Play's AI-generated content policy expects an in-app way to report offensive AI output. Only Play asks for it, so only the Play build has it.

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Report link under what a creature said (log lines of agents and their thinking) | yes: opens the share sheet with the output, speaker and creature id pre-filled; nothing is sent by the app itself | not built (not required) | not built (not required) | not built (not required) | not built (not required) |

Notes. It lives in the existing log (`WorldLogView`), as one link under an agent's line, through `LocalAiOutputReport`; no new screen, no new setting. The keeper reads the pre-filled text and sends it where they choose; the recipient is the keeper's choice until the owner enters a support address in `AiOutputReporting.SUPPORT_EMAIL` (`androidApp/src/play`). It carries no key and no other log line.

## Chat bots

[Chat bots](Chat-Bots.md): a Telegram bot and a Discord bot for notifications, status and run control from the keeper's own chat. Outbound connections only.

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Telegram bot (long polling) | limit (a phone cannot hold the connection) | limit | built, off until a token is kept under Settings › Chat bots (Listen, pairing code, Unpair) | limit (a browser tab cannot hold it) | yes (`aive serve`, from the environment) |
| Discord bot (Gateway direct messages) | limit | limit | built, off (same) | limit | yes (same) |
| `/status`, `/hives`, `/runs`, `/run`, `/stop` (confirmed) | limit | limit | built, off | limit | yes |
| Notifications of what needs the keeper | limit | limit | built, off | limit | yes |
| Post to my chat step | limit | limit | built, off | limit | yes (fails with a reason until a bot is paired) |
| Token entry and pairing code in the app | n/a | n/a | built (Settings › Chat bots: bot token, Listen, the pairing code, Unpair, Forget token; `SettingsMore.kt`) | n/a | n/a (token from the environment; code printed on the daemon's output) |
| Approving or rejecting from chat | never | never | never | never | never |

## Role surfaces and local scripts

Headless runtime integrations a role can use without a provider: the spreadsheet and SQLite surfaces a role may attach, and a JavaScript step run on the device (`ScriptRunner.LocalSandbox`). Web and CLI register neither (`webApp` and `cliApp`'s `HeadlessEngine` pass no role-surface runtime); the CLI would need `DesktopRoleSurfaceIntegration` and `DesktopJavaScriptExecutorIntegration` moved out of `desktopApp` first.

| Capability | Play | GitHub | Desktop | Web | CLI |
|---|---|---|---|---|---|
| Spreadsheet surfaces (CSV, TSV, XLSX; app file, document, HTTPS, Google Sheet) | yes | yes | yes (`DesktopRoleSurfaceIntegration`; document URI is a path or `file:` URI) | not built | not built |
| SQLite surfaces (query, app-owned mutation, replay-safe) | yes | yes | yes (JDBC, same `aive*` name reservation) | not built | not built |
| Local JavaScript step (`LocalSandbox`) | yes (AndroidX JavaScriptEngine) | yes (AndroidX JavaScriptEngine) | yes (QuickJS in WebAssembly, `DesktopJavaScriptExecutorIntegration`) | not built | not built |

Notes.

- Desktop surfaces live under `~/.aive/role-surfaces` (`spreadsheets/`, `databases/`, and one marker file per applied mutation key in `mutations/`); Android keeps the same pieces in the app's private storage and preferences.
- The XLSX reader and writer is one class, `XlsxCodec` (`shared/src/jvmArchiveMain`), compiled into both JVM targets.
- A desktop script that returns a promise fails the step (the QuickJS sandbox is synchronous); on Android it completes with no output.

## What remains, and why

Each needs an owner decision or a larger build than a parity pass:

1. **Deploy the relay Worker** (`relay/`): needs the owner's Cloudflare account. Until then the GitHub build's default relay has nothing behind it.
2. **Remote access in Play**: needs the Play Console foreground-service (`specialUse`) declaration with a video; then set `REMOTE_ACCESS_AVAILABLE = true` in `androidApp/src/play` and move the manifest entries.
3. **Distributed compute in Play**: the owner's 1.0 release decision; set `DISTRIBUTED_COMPUTE_AVAILABLE = true` in `androidApp/src/play` when it should ship.
4. **Desktop and CLI relay host (Remote access)**: `RelayHostLink`, `RelayHostRouter` and `RelaySealedFrames` are plain JVM code but live in the Android module. Moving them to a JVM source set both hosts can share is the closest equivalent; not done because it cannot be compiled or exercised here.
5. **CLI as a headless pool worker**: `aive serve` has no node key store or pool token store. It needs the desktop credential stores moved out of `desktopApp` (or a file-based store with owner-only permissions) and a session started by `HeadlessEngine`.
6. **Web as a pool origin**: needs an asynchronous `ComputeNodeSigner` (Web Crypto ECDSA returns IEEE P1363 and the relay expects DER) and a browser store for the identity; an owner call on whether to hold a device key in page-readable storage.
7. **A2A server on Android and CLI**: the server core is shared (`a2a/A2aServer.kt`); only desktop hosts it. Android would need a foreground service; the CLI could host it directly.
8. **Workflows over the relay while the app is closed**: needs the runtime to run headless on Android.

| Feature | Android | Desktop | Web |
|---|---|---|---|
| LiteRT-LM generative runtime (small tasks, Qwen2.5-0.5B) | Yes (arm64-v8a, x86_64; CPU) | Yes (Windows x64, macOS arm64, Linux x64/arm64; CPU) | No: its JavaScript API is an early preview, and ORT Web has not been run in a browser |
| LiteRT-LM prompt-prefix reuse (cloned primed session per role) | Yes (same engine) | Yes (same engine) | No (no LiteRT-LM web build) |
| ONNX Runtime prompt-prefix reuse (held `present.*` of the role head, small tasks only; shared `OrtPrefixReuse`) | Yes (multi-token tail on the cache branch not yet run on a device) | Yes (same chunked cache-branch reads the plain path already does) | No (no small-task generator in the browser) |
| Prompt-reuse status shown in Settings > This device | Not drawn (the figures are kept, `LocalPlannerSetting.promptReuse`) | Not drawn | No (no on-device small tasks) |

## Local model inference (ONNX)

Android and Desktop run ONNX models through the native ONNX Runtime; Web runs them through ONNX Runtime Web (`BrowserOrt.wasmJs.kt`, WebGPU then WASM, single-threaded). The Web runtime is built and unit-tested for its wire format, but loading ORT and running a model in a real browser have not been verified, and no web model is bundled or registered with the memory layer yet. See [Memory layer](Memory-layer.md).

## World layout: phone and desktop window

A phone (and the web's narrow layouts) has one dock: the open windows (a place, the queen's card, a note) stack over the bottom of the world in `DialogDock`, sharing height with the chat, which gives way to them (`ChatDetents`, `DialogManager`).

A desktop window (`isDesktopApp()`) has three columns, and the chat shares height with nothing:

| Column | Holds | Source |
|---|---|---|
| Left | The popup windows: the open place's panel (`WorldPlacePanel`), then what the world presents as windows, in the order they opened: a creature's card, a note, the camera's controls, the Memory search (`DialogManager` + `DesktopWindowStack`) | `SpatialWorld.kt`, `DesktopColumns.kt` |
| Middle | The chat alone (`WorldPrompts`, `dialogsApart`; its height is the detent fraction of the room under the HUD's top) | `WorldPrompts.kt`, `ChatDetents.kt` |
| Right | The dialogs that hold lists of options: Settings, what waits on the keeper (asks, the plan, MCP consent), the queen's card (`WorldPromptDialogs`, `QueenCard`) | `SpatialWorld.kt` |

The left and right are each window's *preferred* side. `placeDesktopItems` (pure, tested) decides the side it stands on: when a column would press its windows below their floors, or leave them all cramped (together wanting more than the column's height), its newest window that fits whole in the other column moves there; it comes back once its own side has 24dp to spare, and an item keeps its side otherwise (no flapping). When both columns are full nothing moves and each shrinks its windows towards their floors. `DesktopSideColumns` draws every window once, keyed by id, in one layout, so a window keeps its state when it changes side; Escape order does not depend on the side.

Each side column starts under the HUD's bar (80dp), keeps clear of the rail of places and the system bar at its bottom (`desktopColumnBottom`), never of the chat, and shares its own height among the windows in it (each is given a bounded height by `shareRoom`, so nothing scrolls inside a scroll). Widths come from `desktopColumnWidths`: side columns 440dp and the chat up to 640dp, narrowing the chat to no less than 480dp, then the side columns to no less than 320dp as the window narrows. Below about 1200dp the side columns reach over the chat's edges. Escape and Back close the topmost surface as before (`surfaceToClose`; a window in the left column counts as a docked dialog, except the Memory search, which Escape leaves alone).
