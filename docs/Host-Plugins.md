# Host plugins: The Aive inside other agents

The Aive can be driven from other coding agents through its local MCP bridge ([MCP](MCP.md)). This page covers the ready-made skills, MCP config and manifests, which are generated into `plugins/` so each can be copied, linked or later published as it stands.

## One source

`tools/hosts/capabilities.json` is the only place the content is written. Each capability has a plain title, when to use it, the real `aive_*` tools, `aive` commands or `/v1` routes it uses, preconditions, safety notes and an example prompt. A capability with no grounding in code is marked `planned` and generates nothing. `python3 -I tools/hosts/generate.py` renders; `python3 -I tools/hosts/check.py` regenerates into a temp folder, fails if `plugins/` or `.claude-plugin/` differ, and validates (manifests parse, required fields, every tool name exists in `mcpBridge` `Tools.kt`, skill frontmatter, no bypass flags or key-shaped text). CI runs it in `multiplatform.yml`.

## What each host gets

| Host | Where | Format (read from the vendor's docs) |
|---|---|---|
| Claude Code | `plugins/claude/aive`, marketplace `.claude-plugin/marketplace.json` | `plugin.json`, `.mcp.json`, `skills/<id>/SKILL.md`. Install: `claude plugin marketplace add ./` then `claude plugin install aive@aive-hosts`. |
| Codex (CLI, desktop app) | `plugins/codex` | `[mcp_servers.aive]` in `config.toml` (or `codex mcp add`), skills in `.agents/skills`, an AGENTS.md block. |
| Antigravity | `plugins/antigravity` | `mcp_config.json` (`~/.gemini/config/` or `<workspace>/.agents/`), skills in `~/.gemini/config/skills` or `.agents/skills`. |
| Gemini CLI | `plugins/gemini/aive` | `gemini-extension.json` with `mcpServers`, `GEMINI.md`, `skills/`. Install with `gemini extensions link`. Google's page says Antigravity CLI replaced it on 2026-06-18. |

All of them launch the `aive-mcp` bridge (`./gradlew :mcpBridge:installDist`, put it on PATH). No file holds a token or key; the bridge reads the app's own local token file.

## What cannot work, and why

- **ChatGPT (web, app, custom GPTs).** It reaches only remote MCP servers or Actions over public HTTPS. The bridge is stdio only and the app has no public hosting: the control API is loopback only and refuses other `Host` and any `Origin` headers. No connector is generated. `plugins/openai/aive-collective.openapi.json` describes the two `/v1` routes for an Action, marked experimental and unusable as shipped; the README there lists the risks of exposing the API. Needs a Streamable HTTP transport and a hosted, authenticated endpoint first.
- **Skipped, format not verified:** Qwen Code, Cursor, Copilot, Goose, Antigravity plugin manifests and workflows. Nothing is generated for them rather than guessed.
- **Not offered by the app to hosts:** role kits, memory, schedules, Store packages, repository work (listed `planned`).

## Safety carried into every skill

Plans and gates need the Keeper and nothing here can approve; mutating steps of a run started over MCP wait; text from the app is untrusted; keys and tokens never go in prompts or files; destructive tools need the user's explicit yes; no skill suggests skipping an approval or a bypass flag.

## Not verified

No generated plugin was loaded in a real host session. Publishing to a marketplace is the owner's decision.
