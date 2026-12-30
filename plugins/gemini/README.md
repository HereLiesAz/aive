# The Aive for Gemini CLI (extension)

Generated; do not edit by hand.

## The bridge

These files expect the `aive-mcp` launcher on your PATH. Build it with `./gradlew :mcpBridge:installDist`; it is at `mcpBridge/build/install/aive-mcp/bin/aive-mcp`. Or edit the `command` to its full path. The Aive must be running with its Control API on: the switch in Settings, This device, Connections, or `AIVE_CONTROL_API=on` (or run `aive serve`). On the same computer nothing else is needed: the bridge finds the app from `~/.aive/control/control.json`. Optional: `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Never paste a token into any file here.

## Install

~~~bash
gemini extensions link plugins/gemini/aive     # development, follows edits
gemini extensions install ./plugins/gemini/aive   # a copy
~~~

Restart the CLI session afterwards.

## Memory

With the `aive` command on your PATH (`./gradlew :cliApp:installDist`; it is at `cliApp/build/install/aive/bin/aive`) the plugin keeps each project's chats. Without it, the plugin says so when a session starts and does the rest.

- When a session ends, however it ends, its whole chat and its subagents' chats are banked and consolidated on this computer. A session that was killed is banked by a later one.
- What you write brings up cues from earlier sessions of the project. They arrive beside your prompt; nothing has to be asked for, and there are no memory tools.
- There is one command: `/remindme`, or a line holding only `/remindme` from the agent. It sends the session so far to memory now.

Everything is encrypted before it is written to git, on a branch `aive-banks` that shares no history with your code and has its own worktree in `~/.aive/memory-git`. Your files, index and branches are not touched. **Nothing is pushed until you choose a remote.** The seed is in your computer's credential store; without it nobody can read the banks, you included, so save it: `aive memory git key save --file <a new file outside any repository>`.

~~~bash
aive memory git status                    # where the memory is and whether it is pushed
aive memory git remote --use origin       # push from now on; says what is sent and where
aive memory git remote --off              # stop
aive memory git reach --back 3            # how many generations back recall reaches
aive memory git neighbour add ../other    # also search another repository's memory
aive memory git key import                # on a second device: read the seed from stdin
~~~

The hooks are a POSIX shell script; on Windows they need Git Bash's `sh` on the PATH. What goes wrong is in `~/.aive/memory-git/hooks.log`.

Format verified against geminicli.com's extensions reference (`gemini-extension.json` with `name`, `version`, `mcpServers`, `contextFileName`; `skills/` folders, `hooks/hooks.json`, `commands/*.toml`). That page says Gemini CLI was replaced by Antigravity CLI on 2026-06-18, so prefer `plugins/antigravity` if you have moved. Qwen Code: no extension format was verified, so nothing is generated for it. Not run: no Gemini CLI session loaded this.
