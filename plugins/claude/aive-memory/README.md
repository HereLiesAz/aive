# The Aive memory for Claude Code

A Claude Code plugin: the `aive-memory` MCP server, 3 skills and hooks that recall at session start (`SessionStart`) and on each prompt (`UserPromptSubmit`) and keep what mattered when a turn ends (`Stop`). Generated; do not edit by hand.

## The server

These files expect the `aive-memory` launcher on your PATH. Build it with `./gradlew :memoryServer:installDist`; it is at `memoryServer/build/install/aive-memory/bin/aive-memory`. It keeps its banks in `~/.aive-memory` (set `AIVE_MEMORY_HOME` to move them), works with no Aive app running, opens no network connection, and never downloads a model. Settings are a plain file, `~/.aive-memory/config.properties`; no secret goes in any file here.

## Install

~~~bash
claude plugin marketplace add ./
claude plugin install aive-memory@aive-hosts
~~~

Or try it without installing: `claude --plugin-dir plugins/claude/aive-memory`. Check with `claude plugin validate plugins/claude/aive-memory`.

## Hooks

Format read from Claude Code's hooks reference: `hooks/hooks.json` in the plugin, `hookSpecificOutput.additionalContext` for context, `systemMessage` for the line shown to you, `timeout` in seconds. Every hook is one command, `aive-memory hook <event> --host claude`, which answers `{}` and exits 0 on any problem, switch or timeout. `Stop` only saves; it never returns context, because that would make the host carry on.

## Switches

Everything is on by default except the optional second bank (The Aive app's memory). Off-switches, by command or environment variable:

| What | Command | Environment |
|---|---|---|
| Everything | `aive-memory switch off all` | `AIVE_MEMORY=off` |
| Automatic recall | `aive-memory switch off auto-recall` | `AIVE_MEMORY_AUTO_RECALL=off` |
| Automatic saving | `aive-memory switch off auto-save` | `AIVE_MEMORY_AUTO_SAVE=off` |
| One host | `aive-memory switch off host claude` | `AIVE_MEMORY_HOST_CLAUDE=off` |
| One bank | `aive-memory switch off bank <id>` | `AIVE_MEMORY_BANK_<ID>=off` |
| The Aive app as a second bank | `aive-memory switch on app-bank` | `AIVE_MEMORY_APP_BANK=on` |

Each recall prints `Aive memory: recalled N` where the host shows hook messages. Wipe a bank with `aive-memory wipe --bank <id> --yes`; see what is held with `aive-memory status` and `aive-memory export`.

Publishing this to a marketplace is the owner's decision and has not been done. Not run: no Claude Code session loaded it.
