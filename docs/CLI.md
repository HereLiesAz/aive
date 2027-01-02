# The Aive: independent command-line engine

`aive` runs the **real shared workflow engine** without the desktop app. It owns provider sessions, the workflow coordinator, recovery, and a distinct durable SQLite state store. No GUI or desktop process is required.

[`aive-cli`](../rust/crates/aive-cli/README.md) is the full-screen terminal program over that engine: type `aive-cli` and it starts the engine, and stops it when you leave. It attaches to an `aive serve` already running, and with `--app` to the desktop app. The first time, it offers to set your terminal passphrase.

## Install

The standalone package holds its own Java runtime, so the computer needs none.

~~~sh
npm install -g @hereliesaz/aive          # with Node 18 or later (cliApp/npm)
sh scripts/install-cli.sh                # Linux, macOS
powershell -File scripts/install-cli.ps1 # Windows
~~~

Each fetches the newest release's `aive-cli-<version>-<platform>.tar.gz`. Releases carry it for Linux x86-64, Windows x86-64, macOS on Apple silicon and Termux on ARM64 Android. For another computer, or to try a change, build one (JDK 21 and Rust) and give it to the installer:

~~~sh
./gradlew :cliApp:standaloneCli          # cliApp/build/standalone/
sh scripts/install-cli.sh cliApp/build/standalone/aive-cli-*.tar.gz
~~~

From source, with JDK 21:

~~~sh
./gradlew :cliApp:test :cliApp:installDist
# cliApp/build/install/aive/bin/aive
~~~

### Termux (Android)

On a 64-bit ARM phone or tablet:

~~~sh
curl -fLO https://raw.githubusercontent.com/HereLiesAz/aive/main/scripts/install-cli.sh
sh install-cli.sh        # installs openjdk-21 with pkg where there is no Java 21 or newer
aive-cli
~~~

The package (`aive-cli-<version>-termux-aarch64.tar.gz`) carries no Java: Termux's runs the jars. `aive-cli`, the native core and JNA's loader are built for Android. To build one, on Linux with the NDK: `rustup target add aarch64-linux-android`, then `ANDROID_NDK_HOME=<ndk> ./gradlew :cliApp:termuxCli` (`cliApp/build/termux/`).

In Termux there is no system secret store: keys come from the environment ([Secrets](#secrets)), and `aive secrets keep` fails. Android may stop Termux in the background; `termux-wake-lock` holds it awake while swarms work. Not yet run on a phone.

## Foreground execution

~~~sh
export OPENAI_API_KEY=...           # or GEMINI_API_KEY, ANTHROPIC_API_KEY, XAI_API_KEY, etc.
aive run --objective "Audit the documentation" --project Docs
aive run --hive my-hive --objective "Prepare release notes"
aive run --objective "Fix the failing build" --repository .
aive resume
~~~

`run` plans a fresh objective with a connected LLM, or executes a saved hive. It stays alive while the coordinator dispatches agents, polls work, retries, verifies artifacts, and persists state. `resume` goes on with every run that was live. Both follow all live runs, each line naming its run, until none goes on: exit code `0` when all completed, `1` when one failed or was cancelled. Planning a new objective requires an attached interactive terminal; human decisions are confirmed there. What a person has to decide stays pending without a terminal, or when you leave it; the others go on, and once only such runs are left the command exits with code `4`. Nothing is approved automatically.

A run has no repository unless you name one. `--repository` links it to the run's project, and takes a folder on this computer (`.`, `~/work/app` or a full path; the top folder of a Git repository), a `github.com` or `gitlab.com` address, or `owner/name` on GitHub. A saved hive runs in it too. MCP cannot name one: this command does, and `aive-cli` on this computer (`S` on a hive), with the control API's second credential.

`aive eval --arrangements` compares ways of arranging an argument over generated cultures, with the same rule about `--go`, and can keep the results in a store (`--store`). `aive eval` compares models working separately and together on tasks with exact answers, at equal budgets. It asks nothing of any model until you add `--go` ([Collective evaluation](Collective-Evaluation.md)).

## Long-running daemon and API

~~~sh
aive serve                            # separate process; no desktop app
# In a second shell:
aive desk --set-passphrase            # set the terminal passphrase that `aive desk` and `aive-cli` ask for
aive desk                             # the keeper desk: answer what other programs (Claude Code, Codex, Gemini) asked of the daemon; `--once` just looks
aive status --json
aive providers
aive hives list
aive hives create --file hive.json
aive hives draft --prompt "Document the API"
aive runs start --hive-id my-hive --objective "Check release"
aive runs get <run-id>
aive runs events <run-id> --limit 50
aive approvals                        # read only
aive sources                          # read only: which Sources are on
aive agents                           # read only: which vendor CLIs are installed and on
aive runs stop <run-id> --yes
~~~

`serve` uses the same authenticated loopback `ControlApi` and `RuntimeControlHost` as The Aive's desktop JVM runtime, with 23 commands and the same validation and context-taint checks. Its default port is 41246, which nothing else of The Aive's uses. Set `AIVE_HEADLESS_PORT` to change it. `AIVE_HEADLESS_CONTROL_URL` and `AIVE_HEADLESS_TOKEN_FILE` override discovery when needed; they never direct commands to the desktop app automatically. `--json` produces machine-readable responses; `--file -` reads JSON input from stdin; destructive actions require `--yes`. `aive --help` lists all commands.

When the *daemon itself* has a real terminal, its in-process keeper console supports `status`, `approvals`, `approve <task-id>`, `quit`. When the task waits in several runs, name one: `approve <run-id> <task-id>`. Human approval requires an exact second confirmation after showing the task details. MCP and remote commands can send no approval decision, and neither can a bearer of the control token alone: `aive desk` approves over the API only with the desk key your passphrase makes, and `aive-cli` approves down the input of the engine it started, with that same key. One opt-in exception opens it to the token: where the daemon was started with `AIVE_ALLOW_REMOTE_APPROVAL=1`, the control API's `POST /approvals/{run}/{creature}/approve` approves a creature that waits for a person (it never rejects; [Remote API](Remote-API.md)). A service without a terminal leaves gates pending; stop it and use `aive resume` in a keeper terminal.

**What the daemon keeps.** Runs, memory banks (`memory/`) and saved state are under its own directory (`~/.aive/headless`, or `AIVE_HEADLESS_HOME`); its run scores and the queen's suggestions are kept under its own preference keys. The spend caps, each Source's model and Source switches are the desktop app's too: set once on a computer, used by both. Memory consolidates with the programmatic clerks only; a model stage chosen in the app is the app's. A specialist a training run offers is adopted when you approve its offer step, and its lessons are banked in this memory. In `aive-cli`, `:` opens the menus over swarms and creatures: a goal, continuing, rerunning, retrying, holding output, what is still missing, the queen's suggestions, project files. The MCP servers, their tokens and the kept secrets are the app's: hosted Sources offer their tools here as there. A call to a server not always allowed is asked in `aive-cli` (or, for `aive run`, in its terminal); a daemon with neither refuses it.

`aive serve` does not host a compute relay. See [Platform parity](Platform-Parity.md).

`aive-cli` runs its engine as `aive serve --owned`: the same daemon, with no keeper console, which says on its output when it is listening and stops when its input closes. `--owned --look` is for a one-off listing and resumes and schedules nothing.

## Compute pool

`aive serve` can join a [distributed compute](architecture/DISTRIBUTED_COMPUTE.md) pool. It is off unless the environment switches it on or you join one from `aive-cli` (More screen); the desktop app's own pool settings are not read, and `aive run` and `aive resume` never join. What `aive-cli` is told is kept in `devices.json` in the headless state directory (the token in the system store, apart from the app's) and is taken up when the engine starts; `AIVE_COMPUTE=1` wins over all of it.

| Variable | Meaning |
|---|---|
| `AIVE_COMPUTE=1` | Join a pool. Without it every variable below is ignored. |
| `AIVE_COMPUTE_RELAY_URL` | The relay (`wss://` or `https://`; `ws://` only to localhost). Required. |
| `AIVE_COMPUTE_POOL` | The pool ID. Required. |
| `AIVE_RELAY_TOKEN` | The pool token. If unset, the token the desktop app saved in the system store is read. |
| `AIVE_RELAY_OWNER_TOKEN` | The owner token. It lets this device join without an invite (the first device of a pool must use it), revoke others and re-enrol itself. |
| `AIVE_COMPUTE_INVITE` | An invite code made on a device already in the pool (Settings > Other devices, **Invite a new device**). Needed once, to join, unless the owner token is set. It works for 15 minutes. |
| `AIVE_COMPUTE_DEVICE_NAME` | The name other devices see (default `Aive headless`). |
| `AIVE_COMPUTE_SHARE=1` | Take work from the pool. Off by default. |
| `AIVE_COMPUTE_REQUIRE_EXTERNAL_POWER=1` | Take work only while plugged in. |
| `AIVE_COMPUTE_PAIRED_NODES` | The devices this engine sends steps to and takes work from, as `nodeId=code` entries separated by commas; each device shows its node ID and pairing code in Settings > Other devices. None by default, so nothing is sent or taken. The engine prints its own code at start: pair it on the other device too ([pairing](architecture/DISTRIBUTED_COMPUTE.md#encryption-and-pairing)). |

The engine is its own node: its node ID is kept in `compute.json` in the headless state directory and its signing key in the system store, apart from the desktop app's. With no system store (no `secret-tool`, for example) it refuses to join unless `AIVE_ALLOW_PLAINTEXT_SECRETS=1`, because a key lost at exit would have the relay refuse the next start.

It takes only repository operations, and one that changes a repository only with an approval signed by the paired device that sent it ([approvals](architecture/COMPUTE_RELAY_E2E.md#approvals)). It needs `GITHUB_TOKEN` or `GITLAB_TOKEN`, and runs them only for repositories linked to a project in the headless store. `aive run --repository` links one; an engine whose store has none says so and takes no work.

## Runs asked for from outside

Two switches let something other than this computer's own terminal start runs in `aive serve`. Both are off unless the environment switches them on; remote access can also be switched on, its code shown or replaced, and switched off from `aive-cli` (More screen).

| Variable | Meaning |
|---|---|
| `AIVE_A2A_SERVER=on` | Run the [A2A server](A2A.md) for other agents on this computer. It listens on loopback only; there is no switch that opens it to the network. |
| `AIVE_HEADLESS_A2A_PORT` | Its port (default 41247). |
| `AIVE_REMOTE_ACCESS=on` | Hold the [relay link](Remote-API.md#relay), so your own paired app can reach this engine. It opens no port here. |
| `AIVE_REMOTE_RELAY_URL` | Your own relay (`https://`). A change makes a new pairing. |

- **The A2A token** is made on first use and kept in `control/a2a-token` in the headless state directory, readable only by you. Give it to the agents you trust. Delete the file and restart `aive serve` to change it.
- **The pairing** is kept in the system store, one for each state directory. With no system store the link refuses to start unless `AIVE_ALLOW_PLAINTEXT_SECRETS=1`. `aive remote code` shows the pairing code, at a terminal only. Stop `aive serve` before `aive remote pair-again` (a new pairing; the old code stops working) or `aive remote off` (forget it).
- **Starting a run** needs a planning provider. One launch at a time; a run already going on does not hold up a new one. When a reviewer read the plan, it waits in `aive desk` for your yes. With no desk attached it is declined after `AIVE_DESK_DECLINE_AFTER_SECONDS`, like any other request there. The objective counts as outside content, and the run waits at every approval.
- **No repository.** A run asked for from outside has none. Only `aive run --repository` and `aive-cli` (`S` on a hive) link one, and a relay request that names one is refused.
- **Nothing outside approves.** Neither the A2A token nor the pairing code can answer the desk or an approval. A paired app can also run a prompt on your linked Sources, on your quota.

## Local-only management of Sources and CLI agents

~~~sh
aive agents install cli-claude      # `npm install -g <package>`, or the vendor's own install script where there is no package
aive agents enable|disable cli-claude
aive agents test cli-claude         # runs the installed CLI read-only on a tiny prompt (uses your own quota)
aive sources enable|disable openai
~~~

These run **inside the CLI process** and are deliberately not control API commands: no HTTP route, MCP tool or token can install, switch on or run a vendor CLI. Each needs an attached interactive terminal (without one it exits `2` and changes nothing, even with `--yes`) and either `--yes` or the id typed back at the prompt. The only flags are `--yes` and `--json`; a key is never accepted as an argument. They edit the same durable stores as the desktop app (`CliAgentSettings` in the user's `java.util.prefs`, and `ProviderEnablement` in the durable UI state), so a Source switched here shows switched in the desktop app's Evolve › Sources and Evolve › Local agents, and the other way round. `aive agents` and `aive sources` alone remain the read-only listings.

The headless engine uses the vendor CLIs you enabled as providers (`configuredCliProviders()`; they run only after a person-approved plan, [Local CLI agents](Local-CLI-Agents.md)). It honours the Source switches (`ProviderEnablement`) as the desktop app does: a Source switched off is left out of its providers, planner and queen. Providers are built when the engine starts, so switching one while `serve` is running applies at its next start. Its `aive agents` and `aive sources` listings are real: `aive serve` answers from the same views as the desktop app (`ControlViews`).

## Secrets

Passwords and keys your agents use by name and never see ([how it works](architecture/MCP_HOST.md#secrets)). They are the desktop app's own: the names in the user's settings, the values in the system's protected store (macOS Keychain, Secret Service, Windows DPAPI). With no such store, keeping one fails.

~~~sh
aive secrets list                                   # names, notes and who may have each; never a value
aive secrets keep GITHUB_TOKEN "read the issues"    # the value is typed, not shown
aive secrets allow GITHUB_TOKEN cli-claude          # no question from now on
aive secrets deny GITHUB_TOKEN cli-claude
aive secrets remove GITHUB_TOKEN
~~~

These run inside the CLI process, like the commands above. No HTTP route, MCP tool or token reaches them. Everything but `list` needs a person at a terminal; `allow` and `remove` ask for the name to be typed back.

- **A command-line agent** gets a secret when its task names it: `aive run --objective "Fetch the issues with {{secret:GITHUB_TOKEN}}"`. `aive run` and `aive resume` ask at the terminal (`YES`, `ALWAYS`, or Enter to refuse). `aive serve` has nobody to ask, so there it gets only what you allowed before.
- **A remote agent** you connected in the desktop app works here once you allow it a secret: `aive secrets allow AGENT_TOKEN a2a:agent.example`. The secret is its token.
- **A key in the environment** may be a secret's name: `OPENAI_API_KEY='{{secret:OPENAI_KEY}}'`, after `aive secrets allow OPENAI_KEY openai`. This holds for the provider keys, `GITHUB_TOKEN` (`github`) and `GITLAB_TOKEN` (`gitlab`).

Secrets and who may have them are read when an engine starts, so restart `aive serve` after a change.

## State, secrets, and isolation

The headless engine defaults to `~/.aive/headless/` (override with `AIVE_HEADLESS_HOME`). It stores `workflows.db` (SQLite workflow history and events), `engine.lock` (one live engine per state directory) `control/control-token` plus `control/control.json` (token file and nonsecret discovery), and `control/a2a-token` once the A2A server has run. The desktop database `~/.aive/workflows.db` and desktop control port 41242 remain separate. Only `serve` exposes local HTTP listeners; `run` and `resume` work without one. Two engine processes may not run against the same database simultaneously.

API credentials come from the environment, as values or as [secrets](#secrets) by name, and from this computer's protected store, where the desktop app and `aive-cli` keep the keys typed into them (the environment wins; a Linux computer without a Secret Service has no such store): `OPENAI_API_KEY`, `GEMINI_API_KEY`, `ANTHROPIC_API_KEY`, `XAI_API_KEY`, and the supported hosted-provider keys. `GITHUB_TOKEN` adds the GitHub Actions/OpenCode and repository-operation integrations; `GITLAB_TOKEN` adds GitLab repository operations. Secrets are not stored in the workflow database or passed as command-line flags. Platform-only features (local model installers, desktop file chooser, native rendering) are not launched.

CLI results exit `0` on success, `1` on workflow failure/API refusal, `2` on invalid usage, `3` on transport/runtime failure, and `4` for pending human approval without a terminal. See [MCP](MCP.md), [Threat model](THREAT_MODEL.md), [Architecture](architecture/ARCHITECTURE.md).

## Chat bots

`aive serve` can run the Telegram and Discord bots ([Chat bots](Chat-Bots.md)) when the environment switches them on: `AIVE_CHAT_TELEGRAM=on` with `AIVE_TELEGRAM_BOT_TOKEN`, and `AIVE_CHAT_DISCORD=on` with `AIVE_DISCORD_BOT_TOKEN`. Off otherwise. The tokens are read from the environment only and never printed. The pairing code appears on the daemon's output. Chat can read status and start or stop a run through the same host as the control API; it cannot approve anything.

## Memory on a directory of bank files

`aive memory bank | cues | drain` runs the app's own memory layer over a directory of bank files, in this process: no engine, no control API, no network. It banks a finished chat (JSON lines, in shards) as one episode of a run, prints the cue cloud the app would supply for some text, and consolidates what is queued. It has its own exit codes (0 to 6); see [Headless memory engine](architecture/HEADLESS_MEMORY_ENGINE.md).

`aive memory git` keeps the same banks for a project as encrypted commits on a branch of their own, on this computer until you choose a remote. `aive memory git --help` lists its commands; `aive memory hook <claude|codex|gemini> <event>` is what the plugins' hooks call. See [Memory banks in git](architecture/MEMORY_GIT_BANKS.md).
