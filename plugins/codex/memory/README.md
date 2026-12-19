# The Aive memory for Codex

Generated; do not edit by hand.

## The server

These files expect the `aive-memory` launcher on your PATH. Build it with `./gradlew :memoryServer:installDist`; it is at `memoryServer/build/install/aive-memory/bin/aive-memory`. It keeps its banks in `~/.aive/memory/banks`, the app's own folder: one per run, and one each for the run's project and repository (set `AIVE_MEMORY_HOME` to move them), works with no Aive app running, opens no network connection, and never downloads a model. Settings are a plain file, `~/.aive/memory/aive-memory.properties`; no secret goes in any file here.

## Install

1. MCP: `codex mcp add aive-memory -- aive-memory serve` (or paste `config.toml.snippet` into `~/.codex/config.toml`).
2. Hooks: copy `hooks.json` to `~/.codex/hooks.json` (or merge its `hooks` into yours). Codex asks you to review and trust a hook before it runs (`/hooks`).
3. Skills: copy the folders in `skills/` into `~/.agents/skills/`. Optional: append `AGENTS.md` to your repository's own.

Hooks format read from OpenAI's Codex hooks page: `hooks.json`, events `SessionStart`, `UserPromptSubmit`, `SessionEnd`, `transcript_path`, `additionalContext` under `hookSpecificOutput`, timeouts in seconds. Codex's page does not say that `systemMessage` is shown, so the recall line is the first line of the injected context instead, and no notice is printed. Not run: no Codex session loaded these.

## Switches

Everything is on by default except the optional second bank (The Aive app's memory). Off-switches, by command or environment variable:

| What | Command | Environment |
|---|---|---|
| Everything | `aive-memory switch off all` | `AIVE_MEMORY=off` |
| Automatic recall | `aive-memory switch off auto-recall` | `AIVE_MEMORY_AUTO_RECALL=off` |
| Automatic saving | `aive-memory switch off auto-save` | `AIVE_MEMORY_AUTO_SAVE=off` |
| One host | `aive-memory switch off host claude` | `AIVE_MEMORY_HOST_CLAUDE=off` |
| One bank (its file stem, see `status`) | `aive-memory switch off bank <stem>` | `AIVE_MEMORY_BANK_<STEM>=off` |
| The Aive app as a second bank | `aive-memory switch on app-bank` | `AIVE_MEMORY_APP_BANK=on` |

Each recall prints `Aive memory: recalled N` where the host shows hook messages. See what is held with `aive-memory status`. Forgetting, clearing and exporting memory are the app's controls (Settings > Memory); there is no command for them here.

