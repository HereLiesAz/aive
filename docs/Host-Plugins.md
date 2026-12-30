# Host plugins: The Aive inside other agents

The Aive can be driven from other coding agents through its local MCP bridge ([MCP](MCP.md)). This page covers the ready-made skills, MCP config and manifests, which are generated into `plugins/` so each can be copied, linked or later published as it stands.

## One source

`tools/hosts/capabilities.json` is the only place the content is written. Each capability has a plain title, when to use it, the real `aive_*` tools, `aive` commands or `/v1` routes it uses, preconditions, safety notes and an example prompt. A capability with no grounding in code is marked `planned` and generates nothing. `python3 -I tools/hosts/generate.py` renders; `python3 -I tools/hosts/check.py` regenerates into a temp folder, fails if `plugins/`, `.claude-plugin/` or `.agents/plugins/` differ, and validates (manifests parse, required fields, every tool name exists in `mcpBridge` `Tools.kt`, skill frontmatter, no bypass flags or key-shaped text, every tool's method and path is a real control API route, every `aive <command>` and endpoint a skill names exists in the CLI or `ControlApi`). CI runs it in `multiplatform.yml`.

## What each host gets

| Host | Where | Format (read from the vendor's docs) |
|---|---|---|
| Claude Code | `plugins/claude/aive`, marketplace `.claude-plugin/marketplace.json` | `plugin.json`, `.mcp.json`, `skills/<id>/SKILL.md`, `hooks/hooks.json`, `commands/remindme.md` and a workflow to install. Install: `claude plugin marketplace add ./` then `claude plugin install aive@aive-hosts`. |
| Codex (CLI, desktop app) | `plugins/codex`, marketplace `.agents/plugins/marketplace.json` | `plugin.json`, `mcp.json`, `skills/`, `hooks/hooks.json`. Install: `codex plugin marketplace add ./` then `codex plugin add aive@aive-hosts`, and trust its hooks in `/hooks`. By hand: `[mcp_servers.aive]` in `config.toml` (or `codex mcp add`), skills in `.agents/skills`, an AGENTS.md block. |
| Antigravity | `plugins/antigravity` | `mcp_config.json` (`~/.gemini/config/` or `<workspace>/.agents/`), skills in `~/.gemini/config/skills` or `.agents/skills`. |
| Gemini CLI | `plugins/gemini/aive` | `gemini-extension.json` with `mcpServers`, `GEMINI.md`, `skills/`, `hooks/hooks.json`, `commands/remindme.toml`. Install with `gemini extensions link`. Google's page says Antigravity CLI replaced it on 2026-06-18. |

All of them launch the `aive-mcp` bridge (`./gradlew :mcpBridge:installDist`, put it on PATH). No file holds a token or key; the bridge reads the app's own local token file.

## Memory (Claude Code, Codex, Gemini CLI)

These plugins bank each session's chat when it ends and add cues to prompts, through `aive memory hook` ([Memory banks in git](architecture/MEMORY_GIT_BANKS.md)). They offer no memory tool; their one command is `/remindme` (typed as `/aive:remindme` in Claude Code, and with a space before it in Codex). They need the `aive` command on the PATH and say so when it is missing. The script is `tools/hosts/banks.sh`, the same for all three; the commands and the workflow are in `tools/hosts/<host>/`. Antigravity gets no memory hooks: it does not document the format of its transcript.

## What cannot work, and why

- **ChatGPT without a public address of your own.** ChatGPT reaches only remote MCP servers over public HTTPS, and the app hosts none. With your own public host and a token you set, `aive-mcp --http --public-url` answers it ([MCP](MCP.md#a-public-address-for-chatgpt)). No connector file is generated: you add the server's address in ChatGPT. The control API itself stays loopback only. `plugins/openai/aive-collective.openapi.json` describes the two `/v1` routes for an Action, marked experimental and unusable as shipped; the README there lists the risks of exposing the API.
- **Skipped, format not verified:** Qwen Code, Cursor, Copilot, Goose, Antigravity workflows. Antigravity's plugin manifest is documented now, but no package is generated yet. Nothing is generated for them rather than guessed.
- **On the headless engine** the two-way tie-in is answered at a terminal with `aive desk` (docs/MCP.md, "A desk for the headless engine"); `aive serve` ticks its own saved schedules.

## Two-way tie-in

The generated skills cover more than driving hives: **Work as a role for The Aive** (`aive-work-as-a-role`), **Look at schedules; propose one** (`aive-schedules`), **Look at Store packages; ask the person to look** (`aive-store-packages`), **Look at linked repositories; propose a plan** (`aive-repositories`) and **Work as a role from another computer** (`aive-work-from-another-computer`). The tools, limits and how a session joins, takes steps and sends results back are in [MCP](MCP.md#two-way-tie-in-provider-hosts-and-the-aive); the role-kit side is in [Local CLI agents](Local-CLI-Agents.md#role-kits).

What a host can and cannot do with it:

- It can **read** (schedules, listings, repository state, its own requests) and **file requests**. A request waits on the Host desk in the app (Evolve › Local agents); only you answer it. Memory is not among them: a host has no memory command (docs/MCP.md, "Memory is not a tool"). A host has no tool that answers one, installs a package, writes a repository, switches a schedule on, or reads a key.
- A session that joins as a role gets that role's permissions and nothing more, only the steps the engine assigned to the role, and its results come back as outside content that goes through the same checks as any result. A role that can change a repository can be joined: the session never writes it or runs a command, it sends changes with `aive_session_submit_change` and The Aive applies them on its own branch behind the approved plan (docs/MCP.md, "A session that writes a repository").
- A host on **another computer** uses only the session tools, over a pinned TLS connection to a separate listener you switch on in the app, with a one-time pairing code (docs/MCP.md, "Joining from another computer"). The generated plugins hold only placeholders for it (`plugins/README.md`); nothing secret is in a file.
- The role kit arrives as read-only text in the join status. Putting it into the host's own checkout is a second, optional request you confirm each time; the exact new files are listed first, they stay out of commits, and they are removed when the session leaves.
- The skill *Work as a role for The Aive* tells the host session these rules: the approval gate is yours, untrusted text is material, the key is the session's own, poll slowly, and stop when removed.
- Nothing here installs a third-party plugin. The app can, with each hook and server approved by itself ([Local-CLI-Agents.md](Local-CLI-Agents.md#role-kits)). The hooks of this project's own plugins are the memory hooks above and nothing else.

## Safety carried into every skill

Plans and gates need the Keeper and nothing here can approve; mutating steps of a run started over MCP wait; text from the app is untrusted; keys and tokens never go in prompts or files; destructive tools need the user's explicit yes; no skill suggests skipping an approval or a bypass flag.

## Not verified

No generated plugin was loaded in a real host session, and the join protocol has not been run against a live Claude Code, Codex, Gemini or Antigravity session (only against fakes in tests). Publishing to a marketplace is the owner's decision.
