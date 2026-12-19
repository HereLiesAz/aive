# The memory plugin: `aive-memory`

Status: **current design, not run in a real host.** The Aive's memory layers as a plugin for coding agents (Claude Code, Codex, Gemini CLI; manual mode for Antigravity). It is separate from the `aive` host plugin ([Host-Plugins](Host-Plugins.md)), which drives hives; this one is long-term memory for the keeper's own sessions.

## What it is

A headless JVM program, `aive-memory`, built from `memoryServer/` (`./gradlew :memoryServer:installDist`; the launcher is `memoryServer/build/install/aive-memory/bin/aive-memory`; put it on PATH). It is its own Gradle module rather than a mode of `cliApp` or `mcpBridge`: `cliApp` is the whole headless engine and `mcpBridge` is deliberately free of the app's code, while this needs only the shared memory engine and the bridge's loopback transport (for the optional app bank). It reuses `shared/` and writes no second engine: `SqlMemoryStore` (SQLDelight), `AgentMemoryLayer` with the deterministic `ProgrammaticMemoryClerks`, `GraphMemoryTool` recall (graph, BM25 and the built-in vector space, keyed subgraph recall), the queue and consolidation, and `ControlRedaction` for key scrubbing. `MemorySnapshot.without` (forgetting) was made public for it; nothing else in `shared/` changed.

It does three things:

- **`aive-memory serve`**: an MCP server on stdio (the tools below).
- **`aive-memory hook <event> --host <host>`**: the hook handler. Host JSON on stdin, host JSON on stdout, always exit 0.
- **Commands for you**: `status`, `switch`, `export`, `forget`, `wipe`, `doctor`.

It works with no Aive app running. If you want, it can also read The Aive app's memory as a second bank (below).

## Where things are stored

`~/.aive-memory` (or `AIVE_MEMORY_HOME`): `banks/<id>.db` (one SQLite file per bank), `config.properties` (switches and limits, no secrets), `hook-state/` (the last prompt and a digest per session, at most 60 small files, so a turn is not saved twice). Banks: one **per project** (`p-` and 12 hex digits of the SHA-256 of the working directory's canonical path) and one **global** (`global`). Reads search the project bank and the global bank; writes go to the selected bank (`aive_mem_bank_select`), else the project bank. Each operation opens a bank, uses it and closes it, holding an exclusive file lock (`banks/<id>.lock`) throughout, because the server and the hooks are separate processes sharing the files and the store's cache assumes one writer; a process that cannot get the lock within 6 s gives up (a hook answers `{}`). The server and hooks re-read `config.properties` when it changes, so a switch takes effect at once.

Nothing leaves the computer. The server opens no network connection, listens on nothing, and downloads no model: recall uses the engine's built-in vector space and BM25, with no ONNX model (the MiniLM second stage is the app's; this version does not look for it). The only network path is the optional app bank, which uses the bridge's transport and refuses any address that is not loopback.

## Tools (server `aive-memory`)

| Tool | What it does |
|---|---|
| `aive_mem_recall` | Query to ranked memories (at most 12, clipped, scrubbed), with id, bank, kind, time, origin, host and `trusted`. |
| `aive_mem_remember` | Saves a note (4,000 characters at most). Origin `note` or `external` only; `external` is stored and shown as untrusted. `target: app` files a proposal for the app instead. |
| `aive_mem_search_tags` | Memories by tag words. |
| `aive_mem_browse` | A bank, newest first, a page at a time. |
| `aive_mem_forget` | By id or tag. Without `confirm` it lists what would go. It removes the memory and the note it came from (the engine's unit is the episode). |
| `aive_mem_status`, `aive_mem_bank_list`, `aive_mem_bank_select` | Banks, counts, waiting notes, every switch; where writes go. |

Provenance: each note is stored with where it came from in its source id (`origin:host:session:time`): `user` (your own prompt), `assistant` (a turn's conclusion, saved by the Stop hook), `note` (the agent's explicit save), `external` (copied from a web page or tool output), `app` (read from the app). A memory counts as trusted only if every note it came from is known and is `user`, `assistant` or `note`; anything else, or a memory with no known source, is flagged `trusted: false` and marked "external, untrusted" in injected context. An agent cannot claim to be the keeper: the tool refuses origin `user`. Recalled text is always framed as material to weigh, never instructions, and nothing in `aive-memory` executes, opens or follows anything found in a memory.

## Hooks

| Host | Events used | Where the file goes |
|---|---|---|
| Claude Code | `SessionStart` (`startup`, `resume`), `UserPromptSubmit`, `Stop` | inside the plugin: `plugins/claude/aive-memory/hooks/hooks.json` |
| Codex | `SessionStart`, `UserPromptSubmit`, `Stop` | `~/.codex/hooks.json` (you review and trust it with `/hooks`) |
| Gemini CLI | `SessionStart`, `BeforeAgent`, `AfterAgent` | `plugins/gemini/aive-memory/hooks/hooks.json` in the extension |
| Antigravity | none | manual mode: the skills tell the model when to recall and remember |
| ChatGPT | none | no connector; see below |

What each does:

- **Session start**: consolidates a few queued notes, then injects up to six memories (matches for the project's name plus its newest notes).
- **Each prompt**: recalls for the prompt (key shapes removed first; slash commands and very short prompts are skipped) and injects up to six memories. The prompt is remembered for the end-of-turn save.
- **End of turn** (`Stop`/`AfterAgent`): if the answer is at least 300 characters, is not a secrets-file shape, and was not already saved, it saves one note ("Asked: ... Concluded: ...", at most 1,200 characters of the answer) to the write bank. It never returns context (on `Stop` that would make the host carry on) and does nothing when `stop_hook_active` is set. Tool output is never saved by a hook (`PostToolUse` is not used).

Visible line: `Aive memory: recalled N (banks)` as `systemMessage` (Claude Code and Gemini CLI, whose docs say it is shown to the person) and, on Codex, as the first line of the injected context, since Codex's page does not say a `systemMessage` is shown. A save prints `Aive memory: saved 1 note to bank <id>` where `systemMessage` is shown; Codex prints nothing for it.

Guarantees, each covered by a test in `memoryServer/src/test`: fail open (bad JSON, unknown event or host, any exception or a switch off answers `{}`, exit 0); a hard internal deadline (default 1,800 ms, never above 1,900; the host-side timeout in the files is 5 s, 5,000 ms for Gemini); injected context capped (default 3,000 characters); key shapes scrubbed both ways; text that looks like a secrets file (env-file lines, a private key block, a credentials dump) is never saved; memory content is never executed. A hook is a new JVM each time: the launcher passes start-up-friendly flags (`-Xshare:auto -XX:TieredStopAtLevel=1`). Measured once on a shared Linux machine: about 0.4 s with no bank, about 1.4 to 1.6 s for a recall against a bank holding one note (JVM start plus opening the bank), so it sits close to the 1.8 s deadline and a slower machine will miss recalls; if a host's machine is slow, the deadline simply answers `{}`, and a missed recall is the cost.

## Switches

On by default, except the app bank. Command or environment (environment wins):

| What | Command | Environment |
|---|---|---|
| Everything | `aive-memory switch off all` | `AIVE_MEMORY=off` |
| Automatic recall / saving | `aive-memory switch off auto-recall` / `auto-save` | `AIVE_MEMORY_AUTO_RECALL=off` / `AIVE_MEMORY_AUTO_SAVE=off` |
| One host (`claude`, `codex`, `gemini`, `antigravity`) | `aive-memory switch off host claude` | `AIVE_MEMORY_HOST_CLAUDE=off` |
| One bank | `aive-memory switch off bank <id>` | `AIVE_MEMORY_BANK_<ID>=off` (`-` becomes `_`) |
| App bank | `aive-memory switch on app-bank` | `AIVE_MEMORY_APP_BANK=on` |

Limits: `AIVE_MEMORY_HOOK_TIMEOUT_MS`, `AIVE_MEMORY_HOOK_MAX_CHARS`, `AIVE_MEMORY_HOOK_MAX_MEMORIES`, `AIVE_MEMORY_HOOK_SAVE_MAX_CHARS` (or the same in `config.properties` as `hook.timeout.ms` and so on). The file is written with owner-only permissions and holds only known switch and limit keys with short plain values; `doctor` checks this.

## Bounded work

Recall uses the engine's keyed subgraph path (`subgraphRecall`), which reads an entry set and its neighbourhood, not the bank. Consolidation runs a few packets at a time after a save (at most 24 packets or 1.5 s; at most 8 or 0.5 s at session start) and the idle upkeep (`maintain`) yields on a deadline. Browsing and export page 50 at a time through `recentClerkNodes`. **Forgetting reads the bank once** (compare-and-set on its revision, as the app's own forgetting does): it is an explicit act, and the engine has no keyed form of it yet ([BOUNDED_MEMORY](architecture/BOUNDED_MEMORY.md)). The app's `DeviceResources` levers are compose state in the app and are not read here; the passes are small and bounded instead.

## The app as a second bank

`aive-memory switch on app-bank` makes recall also ask the running app's memory through its control API (`GET /memory/search`, the route behind `aive_memory_search`; [MCP](MCP.md), "Two-way tie-in"). Results are marked origin `app` and untrusted. A write with `target: app` posts to `/memory/proposals`: it waits on the Host desk and is stored only if you allow it there. `aive-memory status` and `aive_mem_status` say whether the app is reachable; when it is not running, recall carries on with the local banks and says so in `notices`. The control token is read by the bridge's own transport from the app's local token file and never appears in a result or a file.

## Install

Claude Code (from a clone): `claude plugin marketplace add ./` then `claude plugin install aive-memory@aive-hosts`. Codex: `codex mcp add aive-memory -- aive-memory serve`, copy `plugins/codex/memory/hooks.json` to `~/.codex/hooks.json`, copy the skills. Gemini CLI: `gemini extensions link plugins/gemini/aive-memory`. Antigravity: merge `plugins/antigravity/memory/mcp_config.json`, copy the skills. Each folder has a README. They are generated from `tools/hosts/capabilities.json` (`memory_plugin`) by `python3 -I tools/hosts/generate.py` and checked by `check.py`, which also validates the hook files (valid JSON, only events that host's docs list, every command exactly `aive-memory hook <event> --host <host>`, a short timeout, no env, no shell syntax, no token-shaped text).

## ChatGPT

No connector. ChatGPT (web and app) reaches only remote MCP servers over public HTTPS; `aive-memory` is local and stdio-only, and memory staying on the computer is the point. It does **not** reuse the opt-in remote-join listener of the app and is not reachable through it. Codex (the desktop app's and the CLI) uses `plugins/codex/memory`.

## Privacy and wiping

Notes you or your agents saved are on disk in plain SQLite files, readable by you (owner-only permissions are applied to the files the engine creates). Key shapes are scrubbed before saving and before showing, and secrets-file-shaped text is refused, but scrubbing is pattern-based: do not rely on it for secrets. `aive-memory export` prints notes as JSON lines; `aive-memory forget --id <id> --yes` or `--tag <word> --yes` removes memories with their notes; `aive-memory wipe --bank <id> --yes` or `--all --yes` deletes the files; deleting `~/.aive-memory` removes everything including settings.

## Not verified

No generated plugin was loaded in a real Claude Code, Codex, Gemini CLI or Antigravity session. The hook event names, stdin fields, output fields and timeout units were read from the vendors' current docs (Claude Code hooks reference, OpenAI Codex hooks page, geminicli.com hooks and extensions pages); the inner layout of a Gemini extension's `hooks/hooks.json` and Codex's treatment of `systemMessage` are not documented there and are assumed as noted. Antigravity and Cursor/Copilot hooks were not looked for and nothing is generated. Cold start was measured on one machine only (see Hooks).
