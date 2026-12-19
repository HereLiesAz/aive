# The Aive for Gemini CLI (extension)

Generated; do not edit by hand.

## The bridge

These files expect the `aive-mcp` launcher on your PATH. Build it with `./gradlew :mcpBridge:installDist`; it is at `mcpBridge/build/install/aive-mcp/bin/aive-mcp`. Or edit the `command` to its full path. The Aive must be running with `AIVE_CONTROL_API=on` (or `aive serve`). On the same computer nothing else is needed: the bridge finds the app from `~/.aive/control/control.json`. Optional: `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Never paste a token into any file here.

## Install

~~~bash
gemini extensions link plugins/gemini/aive     # development, follows edits
gemini extensions install ./plugins/gemini/aive   # a copy
~~~

Restart the CLI session afterwards.

Format verified against geminicli.com's extensions reference (`gemini-extension.json` with `name`, `version`, `mcpServers`, `contextFileName`; `skills/` folders). That page says Gemini CLI was replaced by Antigravity CLI on 2026-06-18, so prefer `plugins/antigravity` if you have moved. Qwen Code: no extension format was verified, so nothing is generated for it. Not run: no Gemini CLI session loaded this.

## Not included (planned)

- **The two-way tie-in on the headless engine**: The requests need a person to answer them on a screen, and `aive serve` has none. The tools answer `unavailable` there until the keeper terminal can answer them (an owner decision).
