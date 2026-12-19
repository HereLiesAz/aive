# The Aive memory for Claude Code

A Claude Code plugin: the `aive-memory` MCP server, 3 skills and hooks that inject triggered memory cues on each prompt (`UserPromptSubmit`) and, when the session ends (`SessionEnd`), hand the host's whole chat to the memory layer once, as the app's own session capture does. Generated; do not edit by hand.

## The server

These files expect the `aive-memory` launcher on your PATH. Build it with `./gradlew :memoryServer:installDist`; it is at `memoryServer/build/install/aive-memory/bin/aive-memory`. It keeps its banks in `~/.aive/memory/banks`, the app's own folder: one per run, and one each for the run's project and repository (set `AIVE_MEMORY_HOME` to move them), works with no Aive app running, opens no network connection, and never downloads a model. Settings are a plain file, `~/.aive/memory/aive-memory.properties`; no secret goes in any file here.

## Install

~~~bash
claude plugin marketplace add ./
claude plugin install aive-memory@aive-hosts
~~~

Or try it without installing: `claude --plugin-dir plugins/claude/aive-memory`. Check with `claude plugin validate plugins/claude/aive-memory`.

## Hooks

Format read from Claude Code's hooks reference: `hooks/hooks.json` in the plugin, `hookSpecificOutput.additionalContext` for context, `systemMessage` for the line shown to you, `timeout` in seconds. Every hook is one command, `aive-memory hook <event> --host claude`, which answers `{}` and exits 0 on any problem, switch or timeout. `SessionEnd` reads the `transcript_path` the host gives and banks the complete chat once; a host that dies without an end event deposits nothing.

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

Publishing this to a marketplace is the owner's decision and has not been done. Not run: no Claude Code session loaded it.
