# The Aive for Codex (CLI, and the ChatGPT desktop app's Codex)

Generated; do not edit by hand.

## The bridge

These files expect the `aive-mcp` launcher on your PATH. Build it with `./gradlew :mcpBridge:installDist`; it is at `mcpBridge/build/install/aive-mcp/bin/aive-mcp`. Or edit the `command` to its full path. The Aive must be running with `AIVE_CONTROL_API=on` (or `aive serve`). On the same computer nothing else is needed: the bridge finds the app from `~/.aive/control/control.json`. Optional: `AIVE_CONTROL_URL` and `AIVE_CONTROL_TOKEN_FILE`. Never paste a token into any file here.

## Install

1. Register the MCP server: `codex mcp add aive -- aive-mcp` (or paste `config.toml.snippet` into `~/.codex/config.toml`).
2. Skills: copy the folders in `skills/` into `~/.agents/skills/` (all projects) or `<repo>/.agents/skills/` (one repository).
3. Optional: append `AGENTS.md` to your repository's own `AGENTS.md`.

Verified against OpenAI's Codex docs (MCP `config.toml` tables, `.agents/skills`). One older OpenAI page names `~/.codex/skills`; the current docs say `.agents/skills`. Not run: no Codex session loaded these.

## Not included (planned)

- **Role kits for vendor CLIs**: Written by the app itself (RoleKit, docs/Local-CLI-Agents.md); there is no MCP tool or CLI command to drive it from a host.
- **Query and edit memory**: The MCP bridge has no memory tool (docs/MCP.md lists none).
- **Schedule workflows; Store packages; repository work**: No MCP tool or control API route exists for these; hives made over MCP cannot hold repository operations.
