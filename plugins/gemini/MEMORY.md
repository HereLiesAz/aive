# The Aive memory for Gemini CLI (extension)

Generated; do not edit by hand.

## The server

These files expect the `aive-memory` launcher on your PATH. Build it with `./gradlew :memoryServer:installDist`; it is at `memoryServer/build/install/aive-memory/bin/aive-memory`. It keeps its banks in `~/.aive/memory/banks`, the app's own folder: one per run, and one each for the run's project and repository (set `AIVE_MEMORY_HOME` to move them), works with no Aive app running, opens no network connection, and never downloads a model. Settings are a plain file, `~/.aive/memory/aive-memory.properties`; no secret goes in any file here.

## Install

~~~bash
gemini extensions link plugins/gemini/aive-memory
~~~

Restart the CLI session afterwards.

Verified against geminicli.com: hooks live in `hooks/hooks.json` inside the extension; events `SessionStart`, `BeforeAgent` (cues) and `SessionEnd` (the whole chat from `transcript_path`); `hookSpecificOutput.additionalContext` and `systemMessage` on stdout; `timeout` in milliseconds. The page does not show the extension file's inner layout, so it is written like the `settings.json` hooks block (not run). Google's page says Antigravity CLI replaced Gemini CLI on 2026-06-18.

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

